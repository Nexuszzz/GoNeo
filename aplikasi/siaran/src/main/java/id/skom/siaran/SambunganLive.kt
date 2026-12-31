package id.skom.siaran

import android.content.Context
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Percakapan suara langsung dengan Gemini Live. HP meminta izin sekali pakai ke server siaran, lalu tersambung sendiri ke
 * Google lewat jalur internet yang bukan Wi-Fi drone. Kelas ini tidak menggerakkan apa pun: perintah dari AI hanya
 * diteruskan ke [Pendengar]. Panggil dari thread utama, kecuali [kirimSuara] dan [kirimGambar].
 */
class SambunganLive(context: Context, private val pendengar: Pendengar) {
    interface Pendengar {
        fun siap()
        /** PCM 24 kHz mono 16-bit. Dipanggil dari thread jaringan. */
        fun suara(pcm: ByteArray)
        /** Pilot menyela: buang suara AI yang belum diputar. */
        fun potong()
        fun teks(dariPilot: Boolean, isi: String, giliranBaru: Boolean)
        fun perintah(id: String, nama: String, isi: JSONObject)
        /** Sambungan hilang; [lagi] = sedang dicoba ulang sendiri. */
        fun putus(alasan: String, lagi: Boolean)
    }

    private class Izin(val token: String, val alamat: String, val setup: JSONObject)
    private class Gagal(pesan: String) : Exception(pesan)

    private val simpanan = context.applicationContext.getSharedPreferences("siaran", Context.MODE_PRIVATE)
    private val cakupan = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jalur = JalurInternet(context.applicationContext) { }
    private var kerja: Job? = null
    @Volatile private var soket: WebSocket? = null
    @Volatile private var siap = false
    private var mau = false
    private var ulang = 0
    private var siapPada = 0L
    private var giliranPilot = true
    private var giliranAi = true

    fun diatur() = AturanSiaran.alamat(simpanan.getString("alamat", "")) != null && !simpanan.getString("kunci", "").isNullOrEmpty()
    fun hidup() = mau
    fun tersambung() = siap

    fun mulai() {
        if (mau) return
        mau = true
        ulang = 0
        sambung()
    }

    private fun sambung() {
        kerja?.cancel()
        kerja = cakupan.launch {
            try {
                if (!jalur.siapkan(10_000)) throw Gagal("Tidak ada internet. Nyalakan data seluler.")
                val http = jalur.http()
                val izin = withContext(Dispatchers.IO) { mintaIzin(http) }
                if (!mau) return@launch
                val klien = http.newBuilder().readTimeout(0, TimeUnit.SECONDS).pingInterval(15, TimeUnit.SECONDS).build()
                // Token ada di alamat, jadi alamat ini tidak pernah dicatat ke log.
                soket = klien.newWebSocket(Request.Builder().url("${izin.alamat}?access_token=${android.net.Uri.encode(izin.token)}").build(), Telinga(izin.setup))
                delay(15_000)
                if (!siap && mau) hilang("Gemini Live tidak menjawab.")
            } catch (e: Gagal) {
                berhenti()
                pendengar.putus(e.message ?: "Gagal tersambung.", false)
            }
        }
    }

    private fun mintaIzin(http: OkHttpClient): Izin {
        val asal = AturanSiaran.alamat(simpanan.getString("alamat", "")) ?: throw Gagal("Server belum diatur.")
        val (kode, isi) = try {
            http.newCall(Request.Builder().url("$asal/api/live").header("Authorization", "Bearer ${simpanan.getString("kunci", "")}").post(ByteArray(0).toRequestBody()).build())
                .execute().use { it.code to (it.body?.source()?.let { s -> s.request(65_536); s.buffer.snapshot().utf8() } ?: "") }
        } catch (_: IOException) {
            throw Gagal("Server tidak terjangkau.")
        }
        val j = try { JSONObject(isi) } catch (_: JSONException) { JSONObject() }
        if (kode != 200) throw Gagal(j.optString("error").ifEmpty { if (kode == 404) "Server belum mendukung perintah suara." else "Server menjawab kode $kode." })
        val alamat = j.optString("alamat")
        val setup = j.optJSONObject("setup")
        // Hanya ke Google. Alamat uji di laptop diterima hanya bila server siarannya sendiri juga localhost.
        val uji = asal.startsWith("http://") && Regex("^ws://(127\\.0\\.0\\.1|localhost):\\d+/live$").matches(alamat)
        if (j.optString("token").isEmpty() || setup == null || !(alamat.startsWith("wss://generativelanguage.googleapis.com/") || uji)) throw Gagal("Jawaban server tidak dikenali.")
        return Izin(j.getString("token"), alamat, setup)
    }

    private inner class Telinga(private val setup: JSONObject) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(JSONObject().put("setup", setup).toString()) }
        override fun onMessage(webSocket: WebSocket, text: String) = terima(webSocket, text)
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = terima(webSocket, bytes.utf8())
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); tutup(webSocket, code, reason) }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = tutup(webSocket, response?.code ?: 0, t.javaClass.simpleName)
        private fun tutup(w: WebSocket, kode: Int, sebab: String) {
            Log.i("SURUH", "Live ditutup: $kode ${sebab.take(120)}")
            cakupan.launch { if (w === soket && mau) hilang(if (kode == 1008 || kode == 1007 || kode in 400..499) "Gemini Live menolak sambungan." else "Sambungan Gemini Live terputus.") }
        }
    }

    private fun hilang(alasan: String) {
        val tadiSiap = siap
        siap = false
        soket?.cancel()
        soket = null
        if (tadiSiap && SystemClock.elapsedRealtime() - siapPada > 30_000) ulang = 0
        if (mau && tadiSiap && ulang < 2) {
            ulang++
            pendengar.putus(alasan, true)
            sambung()
        } else {
            berhenti()
            pendengar.putus(alasan, false)
        }
    }

    private fun terima(w: WebSocket, teks: String) {
        if (w !== soket) return
        val p = try { JSONObject(teks) } catch (_: JSONException) { return }
        val isi = p.optJSONObject("serverContent")
        isi?.optJSONObject("modelTurn")?.optJSONArray("parts")?.let { b ->
            for (i in 0 until b.length()) {
                val data = b.optJSONObject(i)?.optJSONObject("inlineData")?.optString("data").orEmpty()
                if (data.isNotEmpty()) try { pendengar.suara(Base64.decode(data, Base64.DEFAULT)) } catch (_: IllegalArgumentException) { }
            }
        }
        cakupan.launch {
            if (w !== soket || !mau) return@launch
            if (p.has("setupComplete")) { siap = true; siapPada = SystemClock.elapsedRealtime(); giliranPilot = true; giliranAi = true; pendengar.siap() }
            if (isi != null) {
                if (isi.optBoolean("interrupted")) pendengar.potong()
                isi.optJSONObject("inputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }?.let { pendengar.teks(true, it, giliranPilot); giliranPilot = false }
                isi.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }?.let { pendengar.teks(false, it, giliranAi); giliranAi = false; giliranPilot = true }
                if (isi.optBoolean("turnComplete") || isi.optBoolean("interrupted")) { giliranAi = true; giliranPilot = true }
            }
            p.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { f ->
                for (i in 0 until f.length()) f.optJSONObject(i)?.let { pendengar.perintah(it.optString("id"), it.optString("name"), it.optJSONObject("args") ?: JSONObject()) }
            }
            if (p.has("goAway")) hilang("Sesi Gemini Live diperbarui.")
        }
    }

    /** PCM 16 kHz mono 16-bit. Bila internet tertinggal, suara lama dibuang supaya percakapan tidak makin telat. */
    fun kirimSuara(pcm: ByteArray) {
        val s = soket
        if (!siap || s == null || s.queueSize() > 200_000) return
        s.send("{\"realtimeInput\":{\"audio\":{\"mimeType\":\"audio/pcm;rate=16000\",\"data\":\"${Base64.encodeToString(pcm, Base64.NO_WRAP)}\"}}}")
    }
    fun kirimGambar(jpeg: ByteArray) {
        val s = soket
        if (!siap || s == null || s.queueSize() > 60_000) return
        s.send("{\"realtimeInput\":{\"video\":{\"mimeType\":\"image/jpeg\",\"data\":\"${Base64.encodeToString(jpeg, Base64.NO_WRAP)}\"}}}")
    }
    /** Hasil perintah. AI menyampaikannya setelah selesai bicara. */
    fun jawab(id: String, nama: String, berhasil: Boolean, isi: String) {
        val balas = JSONObject().put("id", id).put("name", nama).put("scheduling", "WHEN_IDLE").put("response", JSONObject().put("berhasil", berhasil).put("hasil", isi))
        soket?.takeIf { siap }?.send(JSONObject().put("toolResponse", JSONObject().put("functionResponses", JSONArray().put(balas))).toString())
    }

    fun berhenti() {
        mau = false
        siap = false
        kerja?.cancel()
        kerja = null
        soket?.close(1000, null)
        soket = null
        jalur.tutup()
    }
    fun tutup() { berhenti(); cakupan.cancel() }
}
