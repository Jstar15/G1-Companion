package com.jstar.g1companion.utils

import android.util.Log
import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

/**
 * A ProxySelector wrapper that safely handles SecurityException when accessing APN settings
 * on Android 11+ (API 30+) or on devices restricting APN read access.
 */
class SafeProxySelector(
    private val delegate: ProxySelector = getDefault() ?: NoSuchProxySelector
) : ProxySelector() {

    override fun select(uri: URI?): List<Proxy> {
        return try {
            delegate.select(uri) ?: listOf(Proxy.NO_PROXY)
        } catch (e: SecurityException) {
            Log.w("SafeProxySelector", "SecurityException accessing APN settings, falling back to NO_PROXY: ${e.message}")
            listOf(Proxy.NO_PROXY)
        } catch (e: Exception) {
            Log.w("SafeProxySelector", "Exception resolving proxy, falling back to NO_PROXY: ${e.message}")
            listOf(Proxy.NO_PROXY)
        }
    }

    override fun connectFailed(uri: URI?, sa: SocketAddress?, ioexception: IOException?) {
        try {
            delegate.connectFailed(uri, sa, ioexception)
        } catch (e: Exception) {
            Log.w("SafeProxySelector", "Exception in connectFailed: ${e.message}")
        }
    }

    private object NoSuchProxySelector : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> = listOf(Proxy.NO_PROXY)
        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioexception: IOException?) {}
    }

    companion object {
        @JvmStatic
        fun install() {
            try {
                val current = getDefault()
                if (current !is SafeProxySelector) {
                    setDefault(SafeProxySelector(current ?: NoSuchProxySelector))
                }
            } catch (e: Exception) {
                Log.e("SafeProxySelector", "Failed to install SafeProxySelector: ${e.message}")
            }
        }
    }
}
