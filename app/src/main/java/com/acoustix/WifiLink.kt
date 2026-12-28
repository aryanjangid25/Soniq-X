package com.acoustix
import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.p2p.*
import android.os.Looper
import java.net.*

/** Both phones derive the same group name and password from the acoustic pairing. */
@SuppressLint("MissingPermission")
class WifiLink(context: Context, secret: ByteArray, private val log: (String) -> Unit) {
    private val manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as WifiP2pManager
    private val channel = manager.initialize(context, Looper.getMainLooper(), null)
    private val hex = secret.joinToString("") { "%02x".format(it) }
    private val config = WifiP2pConfig.Builder()
        .setNetworkName("DIRECT-ax-" + hex.take(8)).setPassphrase(hex.substring(8, 40)).build()

    private fun action(name: String, next: () -> Unit) = object : WifiP2pManager.ActionListener {
        override fun onSuccess() = next()
        override fun onFailure(reason: Int) = log("$name failed ($reason). Wi-Fi on? Try again")
    }
    fun host(ready: () -> Unit) = reset { manager.createGroup(channel, config, action("Create group", ready)) }
    fun join(ready: () -> Unit) = reset { manager.connect(channel, config, action("Connect", ready)) }
    private fun reset(next: () -> Unit) = manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
        override fun onSuccess() = next()
        override fun onFailure(reason: Int) = next()
    })
    fun close() { manager.removeGroup(channel, null) }

    companion object {
        const val PORT = 8765
        /** Call off the main thread. */
        fun dial(): Socket {
            repeat(30) {
                val s = Socket()
                try { s.connect(InetSocketAddress("192.168.49.1", PORT), 2000); s.soTimeout = 20000; return s }
                catch (e: Exception) { s.close(); Thread.sleep(1000) }
            }
            error("Could not reach receiver")
        }
    }
}
