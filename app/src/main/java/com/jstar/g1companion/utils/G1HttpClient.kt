package com.jstar.g1companion.utils

import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/**
 * Single shared OkHttp stack for the whole app.
 *
 * Every caller used to build its own [OkHttpClient]. Each client owns a private connection pool
 * **and** a dispatcher thread pool, so the app ended up with nine idle executors, nine TLS session
 * caches and a per-call client leak on the Quick Note upload path (a brand new pool per upload,
 * never evicted). Deriving each caller's client from one base via [OkHttpClient.newBuilder] shares
 * the connection pool, dispatcher and cache while keeping per-call timeouts intact.
 *
 * Every client also carries [SafeProxySelector]. Walkie Talkie and the Quick Note upload were
 * missing it and could throw `SecurityException` on Android 11+ when the platform tried to read
 * APN settings while resolving a proxy.
 */
object G1HttpClient {

    /** Shared connection pool/dispatcher; never handed out directly. */
    private val base: OkHttpClient = OkHttpClient.Builder()
        .proxySelector(SafeProxySelector())
        .build()

    /**
     * Client with the given timeouts, sharing the base connection pool and dispatcher.
     *
     * `readSec = 0` disables the read timeout, which is what WebSocket callers need.
     */
    fun client(connectSec: Long, readSec: Long): OkHttpClient = base.newBuilder()
        .connectTimeout(connectSec, TimeUnit.SECONDS)
        .readTimeout(readSec, TimeUnit.SECONDS)
        .build()

    /** One-shot request/response client (8 s connect, 20 s read) for simple JSON/file calls. */
    fun oneShot(): OkHttpClient = client(connectSec = 8, readSec = 20)
}
