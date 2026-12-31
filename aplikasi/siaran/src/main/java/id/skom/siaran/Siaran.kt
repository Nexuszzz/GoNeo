package id.skom.siaran

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import io.livekit.android.AudioOptions
import io.livekit.android.ConnectOptions
import io.livekit.android.LiveKit
import io.livekit.android.LiveKitOverrides
import io.livekit.android.audio.NoAudioHandler
import io.livekit.android.events.RoomEvent
import io.livekit.android.events.collect
import io.livekit.android.room.Room
import io.livekit.android.room.participant.VideoTrackPublishOptions
import io.livekit.android.room.track.DataPublishReliability
import io.livekit.android.room.track.LocalVideoTrack
import io.livekit.android.room.track.LocalVideoTrackOptions
import io.livekit.android.room.track.Track
import io.livekit.android.room.track.VideoCaptureParameter
import io.livekit.android.room.track.VideoCodec
import io.livekit.android.room.track.VideoEncoding
import java.io.IOException
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import livekit.org.webrtc.EglBase
import livekit.org.webrtc.HardwareVideoEncoderFactory
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONException
import org.json.JSONObject

/**
 * Siaran satu arah dari HP pilot ke halaman nonton. Tidak punya akses ke perintah terbang:
 * kelas ini hanya menerima gambar dan teks telemetri, lalu mengirimkannya lewat LiveKit.
 *
 * Semua metode publik dipanggil dari thread utama. Kegagalan apa pun hanya menghentikan siaran.
 */
class Siaran(context: Context, private val catatan: Catatan) {
    fun interface Catatan { fun tulis(pesan: String) }
    enum class Fase { MATI, MENYIAPKAN, TAYANG, MENYAMBUNG, GAGAL }

    private class Gagal(pesan: String) : Exception(pesan)
    private class Sesi(val pin: String, val tautan: String, val url: String, val token: String, val lamaMs: Long)

    /** Satu sambungan WebRTC. Boleh dibuang dan dibuat ulang tanpa mengganti link penonton. */
    private class Alat {
        var pendengar: Job? = null
        var penjaga: Job? = null
        var sumber: SumberGambar? = null
        @Volatile var ruang: Room? = null
        @Volatile var trek: LocalVideoTrack? = null

        /** Aman dipanggil berkali-kali. Pembongkaran WebRTC bisa memblokir, jadi tidak pernah di thread kendali/UI. */
        fun tutup() {
            val room = ruang; val video = trek
            pendengar?.cancel(); penjaga?.cancel()
            ruang = null; trek = null; sumber = null; pendengar = null; penjaga = null
            if (room == null && video == null) return
            Thread({
                try { video?.stopCapture() } catch (_: Exception) {}
                try { room?.disconnect() } catch (_: Exception) {}
                try { video?.dispose() } catch (_: Exception) {}
                try { room?.release() } catch (_: Exception) {}
            }, "siaran-tutup").start()
        }
    }

    /** Satu siaran dari tombol Mulai sampai Hentikan: satu link dan PIN, walau sambungannya berganti-ganti. */
    private class Putaran(val jalur: JalurInternet) {
        var http: OkHttpClient? = null
        var sesi: Sesi? = null
        var alat: Alat? = null
        var habisPada = Long.MAX_VALUE
        var memulihkan = false
        fun tutup() { alat?.tutup(); alat = null; jalur.tutup() }
    }

    private val app = context.applicationContext
    private val simpanan = app.getSharedPreferences("siaran", Context.MODE_PRIVATE)
    private val daya = app.getSystemService(PowerManager::class.java)
    private val cakupan = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var fase = Fase.MATI
    private var pesan = ""
    private var kerja: Job? = null
    private var putaran: Putaran? = null
    private var qr = ""
    private var ringan = false
    private var mulaiPada = 0L
    private var bingkaiPada = 0L
    private var panasPada = 0L
    private var panas = 0
    private var mengirimData = false

    // ---------------------------------------------------------------- pengaturan
    fun alamat(): String = simpanan.getString("alamat", "").orEmpty()
    fun diatur(): Boolean = alamat().isNotEmpty() && !simpanan.getString("kunci", "").isNullOrEmpty()

    /** @return pesan galat, atau null bila tersimpan. [kunci] kosong berarti memakai kunci lama. */
    fun atur(alamat: String, kunci: String): String? {
        if (aktif()) return "Hentikan siaran dulu sebelum mengubah server."
        val sah = AturanSiaran.alamat(alamat) ?: return "Alamat server tidak valid. Contoh: https://siaran.contoh.com"
        val baru = kunci.trim()
        val pakai = baru.ifEmpty { simpanan.getString("kunci", "").orEmpty() }
        if (pakai.length < 12) return "Kunci pilot minimal 12 karakter."
        if (pakai.any { it !in '!'..'~' }) return "Kunci pilot hanya boleh huruf, angka, dan simbol tanpa spasi."
        simpanan.edit().putString("alamat", sah).putString("kunci", pakai).apply()
        if (fase == Fase.GAGAL) { fase = Fase.MATI; pesan = "" }
        return null
    }

    // ---------------------------------------------------------------- mulai / berhenti
    fun aktif(): Boolean = fase == Fase.MENYIAPKAN || fase == Fase.TAYANG || fase == Fase.MENYAMBUNG

    fun mulai() {
        if (aktif()) return
        if (!diatur()) { fase = Fase.GAGAL; pesan = "Atur server siaran dulu."; return }
        fase = Fase.MENYIAPKAN
        pesan = "Mencari internet…"
        val p = Putaran(JalurInternet(app) { teks -> cakupan.launch { catatan.tulis(teks) } })
        putaran = p
        kerja = cakupan.launch {
            try {
                if (!p.jalur.siapkan(12_000)) throw Gagal("Tidak ada internet. Nyalakan data seluler, lalu coba lagi.")
                pesan = "Menghubungi server lewat ${p.jalur.nama()}…"
                val http = p.jalur.http()
                val sesi = withTimeout(25_000) { withContext(Dispatchers.IO) { bukaSesi(http) } }
                p.http = http
                p.sesi = sesi
                p.habisPada = SystemClock.elapsedRealtime() + sesi.lamaMs
                pesan = "Menyambungkan video…"
                p.alat = sambungkan(http, sesi)
                qr = KodeQr.dataUri(sesi.tautan)
                mulaiPada = SystemClock.elapsedRealtime()
                tayang(p)
                catatan.tulis("$pesan · ${if (ringan) "VP8 540p" else "H.264 720p"}")
            } catch (e: TimeoutCancellationException) {
                gagal(p, "Server siaran tidak menjawab. Periksa sinyal internet HP.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e !is Gagal) catatan.tulis("Siaran gagal: ${e.javaClass.simpleName}: ${e.message}")
                gagal(p, (e as? Gagal)?.message ?: "Siaran gagal dimulai. Periksa internet HP, lalu coba lagi.")
            }
        }
    }

    /** Membuka satu sambungan video. Bila gagal atau dibatalkan, semua yang sempat dibuat ditutup lagi. */
    private suspend fun sambungkan(http: OkHttpClient, sesi: Sesi): Alat {
        val a = Alat()
        try {
            // Memuat WebRTC memakan ratusan ms. Di luar thread utama, supaya tombol Land tidak pernah ikut tertahan.
            val room = withContext(Dispatchers.Default + NonCancellable) {
                LiveKit.create(
                    app,
                    overrides = LiveKitOverrides(
                        okHttpClient = http,
                        // Tanpa mikrofon dan tanpa mengambil fokus audio, supaya suara peringatan aplikasi tidak berubah.
                        audioOptions = AudioOptions(audioHandler = NoAudioHandler(), disableCommunicationModeWorkaround = true),
                    ),
                ).also { a.ruang = it }
            }
            currentCoroutineContext().ensureActive()
            a.pendengar = cakupan.launch { room.events.collect { terima(a, it) } }
            withTimeout(15_000) { room.connect(sesi.url, sesi.token, ConnectOptions(autoSubscribe = false)) }

            val h264 = withContext(Dispatchers.Default) { dukungH264() }
            val laju = if (h264) 20 else 12
            val kamera = SumberGambar()
            val video = withContext(Dispatchers.Default + NonCancellable) {
                room.localParticipant.createVideoTrack(
                    "drone",
                    kamera,
                    // Ukuran sudah diatur di [ukuran]. Tanpa "false", gambar Tello (4:3) dipotong atas-bawahnya menjadi 16:9.
                    LocalVideoTrackOptions(captureParams = VideoCaptureParameter(AturanSiaran.LEBAR_MAKS, AturanSiaran.TINGGI_MAKS, laju, false)),
                ).also { a.trek = it; it.startCapture() }
            }
            currentCoroutineContext().ensureActive()
            val terbit = withTimeout(15_000) {
                room.localParticipant.publishVideoTrack(
                    video,
                    VideoTrackPublishOptions(
                        name = "drone",
                        videoEncoding = VideoEncoding(if (h264) 1_800_000 else 1_000_000, laju),
                        simulcast = false,
                        videoCodec = (if (h264) VideoCodec.H264 else VideoCodec.VP8).codecName,
                        source = Track.Source.CAMERA,
                    ),
                )
            }
            if (!terbit) throw Gagal("Server menolak video siaran.")
            a.sumber = kamera
            ringan = !h264
            return a
        } catch (e: Throwable) {
            a.tutup()
            throw e
        }
    }

    private fun tayang(p: Putaran) {
        fase = Fase.TAYANG
        pesan = "Siaran berjalan lewat ${p.jalur.nama()}"
        val a = p.alat ?: return
        if (a.penjaga == null) a.penjaga = cakupan.launch { jaga(p, a) }
    }

    /**
     * Memastikan server benar-benar menerima siaran. LiveKit bisa butuh ~35 detik untuk sadar jaringan HP berganti;
     * selama itu pilot tidak boleh melihat status "SIARAN" yang palsu.
     */
    private suspend fun jaga(p: Putaran, a: Alat) {
        var terakhir = -1L
        var hidupPada = SystemClock.elapsedRealtime()
        while (true) {
            delay(1500)
            val masuk = byteMasuk(a.ruang ?: return)
            val kini = SystemClock.elapsedRealtime()
            if (masuk >= 0 && masuk != terakhir) {
                terakhir = masuk
                hidupPada = kini
                if (fase == Fase.MENYAMBUNG && a.ruang?.state == Room.State.CONNECTED) tayang(p)
            }
            when (AturanSiaran.nilaiSambungan(kini - hidupPada)) {
                AturanSiaran.Sambungan.SEHAT -> Unit
                AturanSiaran.Sambungan.TERGANGGU -> tandaiTerganggu()
                AturanSiaran.Sambungan.PUTUS -> { pulihkan(p); return }
            }
        }
    }

    /** Total byte balasan dari server; berhenti bertambah berarti jalur ke server putus. -1 bila tidak terbaca. */
    private suspend fun byteMasuk(room: Room): Long = withTimeoutOrNull(1200) {
        suspendCancellableCoroutine { lanjut ->
            room.getPublisherRTCStats { laporan ->
                val jumlah = laporan.statsMap.values.filter { it.type == "candidate-pair" }
                    .sumOf { (it.members["bytesReceived"] as? Number)?.toLong() ?: 0L }
                if (lanjut.isActive) lanjut.resume(jumlah)
            }
        }
    } ?: -1L

    private fun tandaiTerganggu() {
        if (fase != Fase.TAYANG) return
        fase = Fase.MENYAMBUNG
        pesan = "Sinyal internet hilang · menyambung ulang. Link dan PIN tetap sama."
        catatan.tulis("Sinyal siaran hilang · menyambung ulang")
    }

    /** Membuat sambungan baru untuk link dan PIN yang sama, terus dicoba sampai berhasil, dihentikan, atau link habis. */
    private fun pulihkan(p: Putaran) {
        if (putaran !== p || p.memulihkan) return
        val http = p.http ?: return
        val sesi = p.sesi ?: return
        p.memulihkan = true
        tandaiTerganggu()
        p.alat?.tutup()
        p.alat = null
        kerja = cakupan.launch {
            var jeda = 1000L
            while (SystemClock.elapsedRealtime() < p.habisPada) {
                try {
                    if (p.jalur.siapkan(5_000)) {
                        p.alat = sambungkan(http, sesi)
                        p.memulihkan = false
                        tayang(p)
                        catatan.tulis("Siaran tersambung lagi lewat ${p.jalur.nama()}")
                        return@launch
                    }
                } catch (_: TimeoutCancellationException) {
                    // Server belum menjawab; coba lagi di bawah.
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Internet belum stabil; coba lagi di bawah.
                }
                delay(jeda)
                jeda = minOf(jeda * 2, 8000L)
            }
            gagal(p, "Link siaran sudah habis masa berlakunya. Tekan Mulai siaran untuk link baru.")
        }
    }

    private fun bukaSesi(http: OkHttpClient): Sesi {
        val minta = Request.Builder()
            .url("${alamat()}/api/mulai")
            .header("Authorization", "Bearer ${simpanan.getString("kunci", "")}")
            .post(ByteArray(0).toRequestBody())
            .build()
        val (kode, isi) = try {
            http.newCall(minta).execute().use { it.code to (it.body?.source()?.let { s -> s.request(65_536); s.buffer.snapshot().utf8() } ?: "") }
        } catch (e: IOException) {
            throw Gagal("Server siaran tidak terjangkau. Periksa alamat dan internet HP.")
        }
        val json = try { JSONObject(isi) } catch (_: JSONException) { JSONObject() }
        if (kode != 200) throw Gagal(json.optString("error").ifEmpty { "Server siaran menjawab kode $kode." })
        val hasil = Sesi(json.optString("pin"), json.optString("tautan"), json.optString("url"), json.optString("token"), json.optLong("lama") * 1000)
        if (hasil.pin.length != 6 || hasil.tautan.isEmpty() || hasil.url.isEmpty() || hasil.token.isEmpty() || hasil.lamaMs <= 0) {
            throw Gagal("Jawaban server siaran tidak dikenali.")
        }
        return hasil
    }

    private fun dukungH264(): Boolean {
        val egl = EglBase.create()
        return try {
            HardwareVideoEncoderFactory(egl.eglBaseContext, true, false).supportedCodecs.any { it.name.equals("H264", true) }
        } catch (_: RuntimeException) {
            false
        } finally {
            egl.release()
        }
    }

    private fun terima(a: Alat, kejadian: RoomEvent) {
        val p = putaran ?: return
        if (p.alat !== a) return
        when (kejadian) {
            is RoomEvent.Reconnecting -> tandaiTerganggu()
            is RoomEvent.Disconnected -> pulihkan(p)
            else -> Unit
        }
    }

    private fun gagal(p: Putaran, alasan: String) {
        // Percobaan yang sudah dihentikan tidak boleh mengubah status siaran yang baru.
        if (putaran !== p) return
        bersihkan()
        fase = Fase.GAGAL
        pesan = alasan
        catatan.tulis("Siaran berhenti: $alasan")
    }

    fun berhenti(alasan: String) {
        if (!aktif()) return
        kerja?.cancel()
        bersihkan()
        fase = Fase.MATI
        pesan = alasan
        catatan.tulis("Siaran dihentikan: $alasan")
    }

    private fun bersihkan() {
        putaran?.tutup()
        putaran = null; qr = ""
        mengirimData = false
    }

    fun tutup() {
        berhenti("aplikasi ditutup")
        cakupan.cancel()
    }

    // ---------------------------------------------------------------- gambar
    /**
     * Menentukan apakah bingkai baru boleh diambil sekarang. Murah; dipanggil setiap gambar tampil.
     * @param sibuk true saat AI atau rekaman juga sedang membaca layar.
     */
    fun butuhGambar(sibuk: Boolean): Boolean {
        val s = putaran?.alat?.sumber ?: return false
        if (!s.siap()) return false
        val kini = SystemClock.elapsedRealtime()
        if (kini - panasPada >= 2000) {
            panasPada = kini
            panas = if (Build.VERSION.SDK_INT >= 29) daya.currentThermalStatus else 0
        }
        val jeda = AturanSiaran.jedaMs(panas, sibuk, ringan)
        if (jeda == 0L) { berhenti("HP terlalu panas; siaran dimatikan agar kendali tetap lancar"); return false }
        if (kini - bingkaiPada < jeda) return false
        bingkaiPada = kini
        return true
    }

    fun ukuran(lebar: Int, tinggi: Int): IntArray = AturanSiaran.ukuran(lebar, tinggi, ringan)

    /** Mengirim satu gambar. [kembalikan] selalu dipanggil tepat sekali setelah [gambar] boleh dipakai ulang. */
    fun gambar(gambar: Bitmap, kembalikan: Runnable) {
        val s = putaran?.alat?.sumber
        if (s == null) { kembalikan.run(); return }
        s.gambar(gambar.width, gambar.height, kembalikan) { it.drawBitmap(gambar, 0f, 0f, null) }
    }

    private val kuas = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Pengganti video saat simulator, supaya siaran bisa dicoba tanpa drone. Jelas berlabel simulator. */
    fun simulator(x: Double, y: Double, tinggi: Double) {
        val s = putaran?.alat?.sumber ?: return
        if (!s.siap() || SystemClock.elapsedRealtime() - bingkaiPada < 100) return
        bingkaiPada = SystemClock.elapsedRealtime()
        s.gambar(960, 540, null) { lukisSimulator(it, x, y, tinggi) }
    }

    private fun lukisSimulator(k: Canvas, x: Double, y: Double, tinggi: Double) {
        k.drawColor(0xff0d1518.toInt())
        kuas.style = Paint.Style.STROKE; kuas.strokeWidth = 1.5f; kuas.color = 0xff233238.toInt()
        for (i in 0..16) k.drawLine(i * 60f, 0f, i * 60f, 540f, kuas)
        for (i in 0..9) k.drawLine(0f, i * 60f, 960f, i * 60f, kuas)
        val px = (480 + x * 22).toFloat().coerceIn(30f, 930f)
        val py = (270 - y * 12).toFloat().coerceIn(70f, 500f)
        val r = (16 + tinggi * 3).toFloat()
        kuas.color = 0xffb3ff69.toInt(); kuas.strokeWidth = 4f
        for ((dx, dy) in listOf(-1 to -1, 1 to -1, -1 to 1, 1 to 1)) {
            k.drawLine(px, py, px + dx * r, py + dy * r, kuas)
            k.drawCircle(px + dx * r, py + dy * r, r * .55f, kuas)
        }
        kuas.style = Paint.Style.FILL; kuas.textSize = 26f; kuas.color = 0xffe8eff1.toInt()
        k.drawText("SIMULATOR · BUKAN VIDEO KAMERA", 28f, 512f, kuas)
    }

    // ---------------------------------------------------------------- telemetri
    /** Mengirim telemetri tanpa antre: bila kiriman sebelumnya belum selesai, yang ini dilewati. */
    fun telemetri(isi: String) {
        val a = putaran?.alat ?: return
        val room = a.ruang ?: return
        if (a.sumber == null || mengirimData) return
        mengirimData = true
        cakupan.launch {
            try {
                room.localParticipant.publishData(isi.toByteArray(), DataPublishReliability.LOSSY, "telemetri")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Paket telemetri boleh hilang; berikutnya menyusul 200 ms lagi.
            } finally {
                mengirimData = false
            }
        }
    }

    // ---------------------------------------------------------------- status untuk layar
    fun status(lengkap: Boolean): JSONObject {
        val p = putaran
        val s = p?.sesi
        val o = JSONObject()
            .put("fase", fase.name).put("pesan", pesan).put("diatur", diatur())
            .put("detik", if (fase == Fase.TAYANG || fase == Fase.MENYAMBUNG) (SystemClock.elapsedRealtime() - mulaiPada) / 1000 else 0)
            .put("penonton", if (fase == Fase.TAYANG) p?.alat?.ruang?.remoteParticipants?.size ?: 0 else 0)
        if (lengkap) o.put("alamat", alamat()).put("pin", if (qr.isEmpty()) "" else s?.pin ?: "").put("tautan", s?.tautan ?: "").put("qr", qr)
        return o
    }

    fun teksBagikan(): String? = putaran?.sesi?.takeIf { qr.isNotEmpty() }?.let { "Tonton siaran drone: ${it.tautan}\nPIN: ${it.pin}" }
}
