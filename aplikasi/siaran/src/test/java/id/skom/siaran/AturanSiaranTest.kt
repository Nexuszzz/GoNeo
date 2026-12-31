package id.skom.siaran

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AturanSiaranTest {
    @Test fun alamatDirapikan() {
        assertEquals("https://siaran.contoh.com", AturanSiaran.alamat(" siaran.contoh.com/ "))
        assertEquals("https://siaran.contoh.com:8443", AturanSiaran.alamat("https://Siaran.Contoh.com:8443"))
        assertEquals("http://127.0.0.1:8090", AturanSiaran.alamat("http://127.0.0.1:8090/"))
    }

    @Test fun alamatTidakAmanDitolak() {
        for (a in listOf(null, "", "   ", "http://siaran.contoh.com", "http://192.168.1.5:8090", "ftp://a.b", "https://", "server",
            "https://a.b/jalur", "https://a.b?x=1", "https://user:sandi@a.b", "https://a b.com", "javascript://a.b")) {
            assertNull("$a", AturanSiaran.alamat(a))
        }
    }

    @Test fun ukuranProporsionalGenapTanpaDiperbesar() {
        assertArrayEquals(intArrayOf(1280, 720), AturanSiaran.ukuran(1920, 1080, false))
        assertArrayEquals(intArrayOf(960, 540), AturanSiaran.ukuran(1920, 1080, true))
        assertArrayEquals(intArrayOf(960, 720), AturanSiaran.ukuran(1440, 1080, false))
        assertArrayEquals(intArrayOf(640, 360), AturanSiaran.ukuran(641, 361, false))
        assertArrayEquals(intArrayOf(0, 0), AturanSiaran.ukuran(0, 1080, false))
    }

    @Test fun siaranMengalahSaatHpPanasAtauSibuk() {
        assertEquals(50L, AturanSiaran.jedaMs(0, false, false))
        assertEquals(80L, AturanSiaran.jedaMs(1, true, false))
        assertEquals(80L, AturanSiaran.jedaMs(0, false, true))
        assertEquals(100L, AturanSiaran.jedaMs(2, false, false))
        assertEquals(200L, AturanSiaran.jedaMs(3, true, false))
        for (kritis in 4..6) assertEquals(0L, AturanSiaran.jedaMs(kritis, false, false))
    }

    @Test fun sambunganDinilaiDariLamanyaServerDiam() {
        assertEquals(AturanSiaran.Sambungan.SEHAT, AturanSiaran.nilaiSambungan(3999))
        assertEquals(AturanSiaran.Sambungan.TERGANGGU, AturanSiaran.nilaiSambungan(4000))
        assertEquals(AturanSiaran.Sambungan.PUTUS, AturanSiaran.nilaiSambungan(9000))
    }
}
