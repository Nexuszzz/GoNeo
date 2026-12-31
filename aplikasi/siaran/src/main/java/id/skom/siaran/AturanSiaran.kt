package id.skom.siaran

import java.net.URI

/** Aturan murni (tanpa Android) untuk siaran: alamat server, ukuran gambar, dan laju bingkai. */
object AturanSiaran {
    const val LEBAR_MAKS = 1280
    const val TINGGI_MAKS = 720

    /** Status panas Android (PowerManager): 2 = sedang, 3 = parah, 4 ke atas = kritis. */
    private const val PANAS_SEDANG = 2
    private const val PANAS_PARAH = 3
    private const val PANAS_KRITIS = 4

    /**
     * Merapikan alamat server siaran. Hanya https yang diterima, supaya kunci pilot tidak terkirim terbuka;
     * http hanya untuk uji coba lewat kabel ke laptop (localhost).
     * @return alamat tanpa garis miring di akhir, atau null bila tidak sah.
     */
    @JvmStatic
    fun alamat(masukan: String?): String? {
        val teks = masukan?.trim()?.trimEnd('/').orEmpty()
        if (teks.isEmpty()) return null
        val lengkap = if ("://" in teks) teks else "https://$teks"
        val uri = try { URI(lengkap) } catch (_: Exception) { return null }
        val host = uri.host?.lowercase() ?: return null
        if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null || !uri.rawPath.isNullOrEmpty()) return null
        val lokal = host == "localhost" || host == "127.0.0.1"
        val skema = uri.scheme.lowercase()
        if (skema != "https" && !(skema == "http" && lokal)) return null
        if (!lokal && '.' !in host) return null
        return "$skema://$host" + if (uri.port > 0) ":${uri.port}" else ""
    }

    /** Ukuran kiriman: proporsional, genap, tidak pernah diperbesar. [ringan] dipakai saat encoder software. */
    @JvmStatic
    fun ukuran(lebar: Int, tinggi: Int, ringan: Boolean): IntArray {
        if (lebar < 2 || tinggi < 2) return intArrayOf(0, 0)
        val maksL = if (ringan) 960.0 else LEBAR_MAKS.toDouble()
        val maksT = if (ringan) 540.0 else TINGGI_MAKS.toDouble()
        val skala = minOf(1.0, maksL / lebar, maksT / tinggi)
        return intArrayOf(maxOf(2, (lebar * skala).toInt() and 1.inv()), maxOf(2, (tinggi * skala).toInt() and 1.inv()))
    }

    /**
     * Jeda antar bingkai (ms). Kendali terbang selalu didahulukan: siaran melambat saat HP panas,
     * saat merekam/AI berjalan, dan memakai encoder software.
     * @return 0 bila siaran harus berhenti karena HP terlalu panas.
     */
    @JvmStatic
    fun jedaMs(panas: Int, sibuk: Boolean, ringan: Boolean): Long = when {
        panas >= PANAS_KRITIS -> 0L
        panas >= PANAS_PARAH -> 200L
        panas >= PANAS_SEDANG -> 100L
        sibuk || ringan -> 80L
        else -> 50L
    }

    enum class Sambungan { SEHAT, TERGANGGU, PUTUS }

    /** Menilai sambungan dari lamanya server tidak membalas. Balasan normal datang kira-kira tiap detik. */
    @JvmStatic
    fun nilaiSambungan(diamMs: Long): Sambungan = when {
        diamMs >= 9000 -> Sambungan.PUTUS
        diamMs >= 4000 -> Sambungan.TERGANGGU
        else -> Sambungan.SEHAT
    }
}
