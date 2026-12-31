package app.iptvplayer.tv.ui.photo

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.Inet4Address

/** Die IPv4-Adresse im Heimnetz, per WLAN oder Kabel. Ein VPN ist oft das aktive Netz, vom Handy aus aber unerreichbar. */
internal fun lanAddress(context: Context): Inet4Address? {
    val manager = context.getSystemService(ConnectivityManager::class.java) ?: return null

    fun of(network: Network): Inet4Address? {
        val capabilities = manager.getNetworkCapabilities(network) ?: return null
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return null
        if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        ) {
            return null
        }
        // Nur private Adressen, damit der Server nie im Internet steht.
        return manager.getLinkProperties(network)?.linkAddresses
            ?.firstNotNullOfOrNull { link -> (link.address as? Inet4Address)?.takeIf { it.isSiteLocalAddress } }
    }

    @Suppress("DEPRECATION")
    return manager.activeNetwork?.let(::of) ?: manager.allNetworks.firstNotNullOfOrNull(::of)
}
