package tv.lume.launcher

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper

/** Whether the TV is online, and who wants to know when that changes. Main thread only. */
object Net {
    private val main = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashSet<(Boolean) -> Unit>()

    var online = true
        private set

    fun start(context: Context) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        online = manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        // Asked for once, so no list of networks is ever polled or kept.
        runCatching {
            manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) =
                    update(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
                override fun onLost(network: Network) = update(false)
            })
        }
    }

    private fun update(now: Boolean) {
        main.post {
            if (online == now) return@post
            online = now
            listeners.toList().forEach { it(now) }
        }
    }

    fun listen(listener: (Boolean) -> Unit) { listeners += listener }
    fun unlisten(listener: (Boolean) -> Unit) { listeners -= listener }
}
