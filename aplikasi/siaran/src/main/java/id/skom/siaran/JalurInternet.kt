package id.skom.siaran

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Dns
import okhttp3.OkHttpClient

/**
 * Memilih jaringan yang benar-benar punya internet. Wi-Fi drone tidak pernah dipakai untuk siaran;
 * bila HP sedang di Wi-Fi drone, data seluler diminta dan dipakai berdampingan tanpa memutus drone.
 */
internal class JalurInternet(context: Context, private val catat: (String) -> Unit) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    @Volatile private var seluler: Network? = null
    private var permintaan: ConnectivityManager.NetworkCallback? = null
    private var pemantau: ConnectivityManager.NetworkCallback? = null

    /** VALIDATED berarti Android sudah membuktikan ada internet; Wi-Fi drone tidak pernah lolos. */
    private fun berinternet(jaringan: Network?): Boolean {
        val c = cm.getNetworkCapabilities(jaringan ?: return false) ?: return false
        return c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** Dievaluasi setiap kali koneksi dibuka, jadi sambung ulang ikut berpindah bila jaringan berubah. */
    private fun terbaik(): Network? {
        val utama = cm.activeNetwork
        return if (berinternet(utama)) utama else seluler ?: utama
    }

    fun nama(): String {
        val c = cm.getNetworkCapabilities(terbaik() ?: return "tanpa internet") ?: return "tanpa internet"
        return if (c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) "data seluler" else "Wi-Fi/internet HP"
    }

    /** @return true bila ada jalur internet yang bisa dipakai dalam batas waktu. */
    suspend fun siapkan(batasMs: Long): Boolean {
        pantau()
        if (berinternet(cm.activeNetwork)) return true
        mintaSeluler()
        return withTimeoutOrNull(batasMs) {
            while (!berinternet(cm.activeNetwork) && !berinternet(seluler)) delay(200)
            true
        } ?: false
    }

    private fun pantau() {
        if (pemantau != null) return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, c: NetworkCapabilities) {
                if (!c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) mintaSeluler()
            }
            override fun onLost(network: Network) = mintaSeluler()
        }
        try { cm.registerDefaultNetworkCallback(cb); pemantau = cb } catch (_: RuntimeException) {}
    }

    @Synchronized private fun mintaSeluler() {
        if (permintaan != null) return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { seluler = network; catat("Data seluler siap untuk siaran") }
            override fun onLost(network: Network) { if (seluler == network) seluler = null }
        }
        val minta = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        try { cm.requestNetwork(minta, cb); permintaan = cb } catch (e: RuntimeException) {
            catat("Data seluler tidak bisa diminta: ${e.javaClass.simpleName}")
        }
    }

    fun http(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .socketFactory(PabrikSoket())
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                terbaik()?.getAllByName(hostname)?.toList() ?: Dns.SYSTEM.lookup(hostname)
        })
        .build()

    @Synchronized fun tutup() {
        for (cb in listOf(permintaan, pemantau)) if (cb != null) try { cm.unregisterNetworkCallback(cb) } catch (_: RuntimeException) {}
        permintaan = null; pemantau = null; seluler = null
    }

    private inner class PabrikSoket : SocketFactory() {
        private fun pabrik(): SocketFactory = terbaik()?.socketFactory ?: getDefault()
        override fun createSocket(): Socket = pabrik().createSocket()
        override fun createSocket(host: String, port: Int): Socket = pabrik().createSocket(host, port)
        override fun createSocket(host: String, port: Int, l: InetAddress, lp: Int): Socket = pabrik().createSocket(host, port, l, lp)
        override fun createSocket(host: InetAddress, port: Int): Socket = pabrik().createSocket(host, port)
        override fun createSocket(host: InetAddress, port: Int, l: InetAddress, lp: Int): Socket = pabrik().createSocket(host, port, l, lp)
    }
}
