package id.skom.siaran

import android.graphics.Bitmap
import android.util.Base64
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.io.ByteArrayOutputStream

internal object KodeQr {
    /** QR sebagai data URI PNG; satu piksel per modul, diperbesar oleh CSS. */
    fun dataUri(isi: String): String {
        val m = QRCodeWriter().encode(isi, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 2))
        val piksel = IntArray(m.width * m.height) { i -> if (m[i % m.width, i / m.width]) 0xff000000.toInt() else 0xffffffff.toInt() }
        val gambar = Bitmap.createBitmap(piksel, m.width, m.height, Bitmap.Config.ARGB_8888)
        val keluar = ByteArrayOutputStream()
        gambar.compress(Bitmap.CompressFormat.PNG, 100, keluar)
        gambar.recycle()
        return "data:image/png;base64," + Base64.encodeToString(keluar.toByteArray(), Base64.NO_WRAP)
    }
}
