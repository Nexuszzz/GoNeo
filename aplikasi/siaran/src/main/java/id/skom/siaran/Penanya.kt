package id.skom.siaran

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONException
import org.json.JSONObject

/**
 * Mengirim satu pertanyaan pilot ke server siaran, yang meneruskannya ke Gemini. Memakai alamat dan kunci pilot yang sama
 * dengan siaran, dan jalur internet yang sama: Wi-Fi drone tidak pernah dipakai. Panggil dari thread utama.
 */
class Penanya(context: Context) {
    fun interface Hasil {
        /** Tepat satu yang terisi. [galat] ditulis untuk pilot. */
        fun terima(jawaban: String?, galat: String?)
    }

    private val simpanan = context.applicationContext.getSharedPreferences("siaran", Context.MODE_PRIVATE)
    private val cakupan = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jalur = JalurInternet(context.applicationContext) { }
    private val utama = Handler(Looper.getMainLooper())
    private val istirahat = Runnable { jalur.tutup() }
    private var kerja: Job? = null

    private fun alamat() = AturanSiaran.alamat(simpanan.getString("alamat", ""))
    fun diatur() = alamat() != null && !simpanan.getString("kunci", "").isNullOrEmpty()

    /** Dipanggil saat pilot mulai bertanya, supaya data seluler sudah siap ketika pertanyaannya selesai. */
    fun bersiap() {
        if (!diatur()) return
        utama.removeCallbacks(istirahat)
        utama.postDelayed(istirahat, 90_000)
        cakupan.launch { jalur.siapkan(8_000) }
    }

    fun tanya(isi: String, hasil: Hasil) {
        batal()
        val tujuan = alamat()
        val kunci = simpanan.getString("kunci", "").orEmpty()
        if (tujuan == null || kunci.isEmpty()) { hasil.terima(null, "Server belum diatur."); return }
        bersiap()
        kerja = cakupan.launch {
            if (!jalur.siapkan(3_000)) { hasil.terima(null, "Tidak ada internet."); return@launch }
            // Batas waktu utuh, termasuk mengunggah gambar lewat sinyal seluler yang lemah.
            val jawab = withTimeoutOrNull(BATAS_MS + 500) { withContext(Dispatchers.IO) { kirim(tujuan, kunci, isi) } } ?: (null to "Internet terlalu lambat.")
            hasil.terima(jawab.first, jawab.second)
        }
    }

    private fun kirim(tujuan: String, kunci: String, isi: String): Pair<String?, String?> {
        val minta = Request.Builder().url("$tujuan/api/tanya").header("Authorization", "Bearer $kunci")
            .post(isi.toByteArray().toRequestBody("application/json".toMediaType())).build()
        return try {
            jalur.http().newBuilder().callTimeout(BATAS_MS, TimeUnit.MILLISECONDS).build().newCall(minta).execute().use { r ->
                val teks = r.body?.source()?.let { s -> s.request(16_384); s.buffer.snapshot(minOf(s.buffer.size, 16_384L).toInt()).utf8() }.orEmpty()
                val json = try { JSONObject(teks) } catch (_: JSONException) { JSONObject() }
                val jawaban = json.optString("jawaban").trim()
                if (r.code == 200 && jawaban.isNotEmpty()) jawaban to null
                else null to json.optString("error").ifEmpty { if (r.code == 404) "Server belum mendukung tanya jawab." else "Server menjawab kode ${r.code}." }
            }
        } catch (e: IOException) {
            null to if (e is ConnectException || e is UnknownHostException) "Server tidak terjangkau." else "Internet terlalu lambat."
        }
    }

    fun batal() { kerja?.cancel(); kerja = null }
    fun tutup() { batal(); utama.removeCallbacks(istirahat); jalur.tutup(); cakupan.cancel() }

    private companion object { const val BATAS_MS = 13_000L }
}
