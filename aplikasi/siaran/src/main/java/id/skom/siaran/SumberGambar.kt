package id.skom.siaran

import android.content.Context
import android.graphics.Canvas
import android.view.Surface
import java.util.concurrent.atomic.AtomicBoolean
import livekit.org.webrtc.CapturerObserver
import livekit.org.webrtc.SurfaceTextureHelper
import livekit.org.webrtc.VideoCapturer

/**
 * Sumber video WebRTC yang digambar lewat Canvas perangkat keras di thread sendiri.
 * Paling banyak satu bingkai antre: bila belum selesai, bingkai baru dibuang, bukan ditumpuk.
 */
internal class SumberGambar : VideoCapturer {
    private val kunci = Any()
    private var pembantu: SurfaceTextureHelper? = null
    private var pengamat: CapturerObserver? = null
    private var permukaan: Surface? = null
    private var lebar = 0
    private var tinggi = 0
    private var berjalan = false
    private val sibuk = AtomicBoolean()

    override fun initialize(helper: SurfaceTextureHelper, context: Context, observer: CapturerObserver) = synchronized(kunci) {
        pembantu = helper
        pengamat = observer
        permukaan = Surface(helper.surfaceTexture)
    }

    override fun startCapture(width: Int, height: Int, framerate: Int) = synchronized(kunci) {
        val helper = pembantu ?: return@synchronized
        if (berjalan) return@synchronized
        berjalan = true
        pengamat?.onCapturerStarted(true)
        helper.startListening { bingkai -> pengamat?.onFrameCaptured(bingkai) }
    }

    override fun stopCapture() = synchronized(kunci) {
        if (!berjalan) return@synchronized
        berjalan = false
        pembantu?.stopListening()
        pengamat?.onCapturerStopped()
        Unit
    }

    override fun changeCaptureFormat(width: Int, height: Int, framerate: Int) = Unit
    override fun isScreencast() = false

    override fun dispose() {
        stopCapture()
        synchronized(kunci) { permukaan?.release(); permukaan = null; pembantu = null; pengamat = null }
    }

    fun siap() = !sibuk.get()

    /** [selesai] selalu dipanggil tepat sekali, juga bila bingkai dibuang. */
    fun gambar(l: Int, t: Int, selesai: Runnable?, lukis: (Canvas) -> Unit) {
        val helper = synchronized(kunci) { if (berjalan) pembantu else null }
        if (helper == null || !sibuk.compareAndSet(false, true)) { selesai?.run(); return }
        val masuk = helper.handler.post {
            try {
                synchronized(kunci) {
                    val s = permukaan
                    if (berjalan && s != null && s.isValid) {
                        if (l != lebar || t != tinggi) { helper.setTextureSize(l, t); lebar = l; tinggi = t }
                        val kanvas = s.lockHardwareCanvas()
                        try { lukis(kanvas) } finally { s.unlockCanvasAndPost(kanvas) }
                    }
                }
            } catch (_: RuntimeException) {
                // Permukaan sedang ditutup; bingkai ini cukup dilewati.
            } finally {
                sibuk.set(false)
                selesai?.run()
            }
        }
        if (!masuk) { sibuk.set(false); selesai?.run() }
    }
}
