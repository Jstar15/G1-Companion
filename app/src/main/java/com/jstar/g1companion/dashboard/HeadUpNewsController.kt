package com.jstar.g1companion.dashboard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Log
import com.jstar.g1companion.repository.G1Repository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * App-scoped Dashboard session controller owned by [G1Repository].
 *
 * Manages:
 * - Serialized connect / reconnect initialization (`0x04` → `0x06 0x16` → `0x06 0x07` → `0x06 0x0C` → `0x22`)
 * - Native clock & weather header sync (`0x06 0x16`), refreshed on connect, every 15 minutes in
 *   the background, and immediately on system clock / timezone changes
 * - Native right-hand `0x1E` Quick Note widgets (Weather, News, Stocks), rotated on look-up
 *   (`OpenDashboard`, deduplicated across L+R stems) or optional auto-change timer
 *
 * Stays completely out of the way whenever Translate, Transcribe, AI, Teleprompt, or Navigate is active.
 */
class HeadUpNewsController(
    context: Context,
    private val repository: G1Repository,
    private val scope: CoroutineScope,
    private val newsService: DashboardNewsService = DashboardNewsService(),
    private val weatherService: DashboardWeatherService = DashboardWeatherService(context.applicationContext),
    private val stocksService: DashboardStocksService = DashboardStocksService()
) {
    companion object {
        private const val TAG = "HeadUpNews"
        private const val QUICK_NOTE_SLOT = DashboardQuickNoteFrame.DEFAULT_SLOT
        private const val CONNECT_SETTLE_DELAY_MS = 2_200L
        private const val PERIODIC_SYNC_INTERVAL_MS = 15 * 60 * 1_000L
        private const val HEAD_UP_DEDUPE_MS = 600L
    }

    private val appContext = context.applicationContext
    private val prefs = DashboardPrefs(appContext)
    private val sendMutex = Mutex()
    private var seq: Int = 0x40
    @Volatile private var hasSeeded: Boolean = false
    @Volatile private var lastHeadUpMs: Long = 0L
    @Volatile private var timeReceiverRegistered: Boolean = false
    private var connectInitJob: Job? = null
    private var periodicSyncJob: Job? = null
    private var activeJob: Job? = null
    private var autoRotateJob: Job? = null

    private val timeChangeReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action == Intent.ACTION_TIME_CHANGED || action == Intent.ACTION_TIMEZONE_CHANGED) {
                Log.i(TAG, "System $action -> re-syncing G1 clock (0x06 0x16)")
                scope.launch(Dispatchers.IO) {
                    syncTimeAndWeather(forceWeatherRefresh = false)
                }
            }
        }
    }

    fun onConnectedChanged(connected: Boolean) {
        connectInitJob?.cancel()
        connectInitJob = null
        periodicSyncJob?.cancel()
        periodicSyncJob = null
        autoRotateJob?.cancel()
        autoRotateJob = null
        activeJob?.cancel()
        activeJob = null

        if (!connected) {
            hasSeeded = false
            unregisterTimeReceiver()
            return
        }

        registerTimeReceiver()
        connectInitJob = scope.launch(Dispatchers.IO) {
            delay(CONNECT_SETTLE_DELAY_MS)
            if (repository.connectedG1 == null) return@launch
            if (!repository.displayManager.isInNativeMode()) {
                val cfg = prefs.load()
                applyDashboardModeAndSettings(cfg, includeClockSync = true)
            }
            prewarmIfEnabled()
            startPeriodicSync()
            syncAutoRotate()
        }
    }

    /**
     * Pushes `0x04` settings, optional `0x06 0x16` clock+weather, `0x06 0x07` layout,
     * `0x06 0x0C` content slot (Full mode), and `0x22 0x05` nudge sequentially under [sendMutex].
     */
    suspend fun applyDashboardModeAndSettings(
        cfg: DashboardConfig = prefs.load(),
        includeClockSync: Boolean = false
    ): Boolean {
        val g1 = repository.connectedG1 ?: return false
        if (repository.displayManager.isInNativeMode()) return false
        return sendMutex.withLock {
            runCatching { g1.sendDashboardSettings(cfg.toJson()) }
            delay(60L)
            if (includeClockSync) {
                sendTimeWeatherLocked(g1, cfg, weatherService.peekCached())
                delay(60L)
            }
            runCatching {
                g1.sendDashboardLayout(
                    DashboardLayoutFrame.build(seq = seq++ and 0xFF, mode = cfg.mode)
                )
            }
            if (cfg.mode != DashboardDisplayMode.MINIMAL) {
                delay(60L)
                runCatching {
                    g1.sendDashboardContent(DashboardContentFrame.build(seq = seq++ and 0xFF))
                }
            }
            delay(60L)
            runCatching { g1.sendDashboardNudge(DashboardLayoutFrame.nudge(seq++ and 0xFF)) }
            true
        }
    }

    fun prewarmIfEnabled() {
        val cfg = prefs.load()
        // Always refresh weather in the background so the native 0x06 left-hand header stays populated
        // even when News or Stocks occupies the right-hand 0x1E panel.
        scope.launch(Dispatchers.IO) {
            val hadCached = weatherService.peekCached() != null
            val snap = weatherService.fetchWeather(force = false)
            if (snap != null && !repository.displayManager.isInNativeMode()) {
                if (!hadCached) {
                    syncTimeAndWeather(snapshot = snap)
                }
                if (cfg.widget == DashboardWidget.WEATHER && cfg.mode != DashboardDisplayMode.MINIMAL) {
                    sendWeatherToGlasses(snap, syncClock = false)
                }
            }
        }
        if (cfg.mode == DashboardDisplayMode.MINIMAL) return
        when (cfg.widget) {
            DashboardWidget.NEWS -> scope.launch(Dispatchers.IO) {
                if (newsService.isCacheStale(cfg.newsSource)) {
                    newsService.refresh(cfg.newsSource)
                }
                if (!hasSeeded && !repository.displayManager.isInNativeMode()) {
                    newsService.nextCached(cfg.newsSource)?.let {
                        if (sendHeadlineToGlasses(it)) hasSeeded = true
                    }
                }
            }
            DashboardWidget.WEATHER -> Unit
            DashboardWidget.STOCKS -> scope.launch(Dispatchers.IO) {
                if (stocksService.isCacheStale(cfg.stockWatchlist)) {
                    stocksService.refresh(cfg.stockWatchlist)
                }
                if (!hasSeeded && !repository.displayManager.isInNativeMode()) {
                    stocksService.nextCached(cfg.stockWatchlist)?.let {
                        if (sendStockToGlasses(it)) hasSeeded = true
                    }
                }
            }
        }
    }

    /** Background 15-minute weather & clock refresh so look-up is instant (never waits on GPS/HTTP). */
    private fun startPeriodicSync() {
        periodicSyncJob?.cancel()
        periodicSyncJob = scope.launch(Dispatchers.IO) {
            while (isActive && repository.connectedG1 != null) {
                delay(PERIODIC_SYNC_INTERVAL_MS)
                if (repository.connectedG1 == null) break
                if (repository.displayManager.isInNativeMode()) continue
                val cfg = prefs.load()
                val snap = weatherService.fetchWeather(force = false)
                syncTimeAndWeather(snapshot = snap)
                if (snap != null && cfg.widget == DashboardWidget.WEATHER && cfg.mode != DashboardDisplayMode.MINIMAL) {
                    sendWeatherToGlasses(snap, syncClock = false)
                }
            }
        }
    }

    /** Starts or stops the background auto-cycle timer for News or Stocks. */
    fun syncAutoRotate() {
        autoRotateJob?.cancel()
        autoRotateJob = null
        val cfg = prefs.load()
        val intervalSec = cfg.newsRotation.seconds
        val canCycle = cfg.mode != DashboardDisplayMode.MINIMAL && (cfg.newsEnabled || cfg.stocksEnabled)
        if (!canCycle || intervalSec <= 0 || repository.connectedG1 == null) return

        autoRotateJob = scope.launch(Dispatchers.IO) {
            Log.i(TAG, "Auto-rotate ${cfg.widget.label} timer started (every ${intervalSec}s)")
            while (isActive && repository.connectedG1 != null) {
                delay(intervalSec * 1_000L)
                val latest = prefs.load()
                if (latest.mode == DashboardDisplayMode.MINIMAL || latest.newsRotation.seconds <= 0) break
                if (repository.displayManager.isInNativeMode()) continue
                when (latest.widget) {
                    DashboardWidget.NEWS -> rotateNewsOnce(latest.newsSource)
                    DashboardWidget.STOCKS -> rotateStockOnce(latest.stockWatchlist)
                    DashboardWidget.WEATHER -> break
                }
            }
        }
    }

    fun onHeadUp() {
        val now = System.currentTimeMillis()
        if (now - lastHeadUpMs < HEAD_UP_DEDUPE_MS) return
        lastHeadUpMs = now

        val cfg = prefs.load()
        if (repository.connectedG1 == null) return
        if (cfg.mode == DashboardDisplayMode.MINIMAL) return
        if (repository.displayManager.isInNativeMode()) {
            Log.d(TAG, "Skipped head-up widget (native mode active)")
            return
        }

        activeJob?.cancel()
        activeJob = scope.launch(Dispatchers.IO) {
            when (cfg.widget) {
                DashboardWidget.NEWS -> rotateNewsOnce(cfg.newsSource)
                DashboardWidget.STOCKS -> rotateStockOnce(cfg.stockWatchlist)
                DashboardWidget.WEATHER -> {
                    val cached = weatherService.peekCached()
                    if (cached != null && !hasSeeded) {
                        sendWeatherToGlasses(cached, syncClock = false)
                    }
                    // If stale, refresh in background (detached from activeJob so looking down doesn't abort it).
                    if (weatherService.isStale()) {
                        scope.launch(Dispatchers.IO) {
                            val fresh = weatherService.fetchWeather(force = false)
                            if (fresh != null && !repository.displayManager.isInNativeMode()) {
                                sendWeatherToGlasses(fresh, syncClock = true)
                            }
                        }
                    }
                }
            }
        }
    }

    fun onHeadDown() {
        activeJob?.cancel()
        activeJob = null
    }

    suspend fun fetchWeather(force: Boolean = false): WeatherSnapshot? =
        weatherService.fetchWeather(force = force)

    fun peekWeather(): WeatherSnapshot? = weatherService.peekCached()

    suspend fun sendWeatherToGlasses(
        snapshot: WeatherSnapshot,
        syncClock: Boolean = true
    ): Boolean {
        if (syncClock) {
            syncTimeAndWeather(snapshot = snapshot)
        }
        return sendQuickNote(title = snapshot.quickNoteTitle(), body = snapshot.quickNoteBody())
    }

    /**
     * Pushes the 22-byte FW 1.6.6 `0x06 0x16` Time & Weather frame to both stems so the glasses'
     * native clock, date, and weather icon stay synced with the phone.
     */
    suspend fun syncTimeAndWeather(
        forceWeatherRefresh: Boolean = false,
        snapshot: WeatherSnapshot? = null
    ): Boolean {
        val g1 = repository.connectedG1 ?: return false
        if (repository.displayManager.isInNativeMode()) return false
        val snap = snapshot ?: if (forceWeatherRefresh) {
            weatherService.fetchWeather(force = true)
        } else {
            weatherService.peekCached()
        }
        val cfg = prefs.load()
        return sendMutex.withLock {
            val ok = sendTimeWeatherLocked(g1, cfg, snap)
            delay(40L)
            runCatching { g1.sendDashboardNudge(DashboardLayoutFrame.nudge(seq++ and 0xFF)) }
            ok
        }
    }

    private suspend fun sendTimeWeatherLocked(
        g1: com.jstar.g1companion.core.G1,
        cfg: DashboardConfig,
        snap: WeatherSnapshot?
    ): Boolean {
        val frame = DashboardTimeWeatherFrame.build(
            seq = seq++ and 0xFF,
            epochMs = DashboardTimeWeatherFrame.localEpochMs(),
            weatherIconId = snap?.let {
                DashboardTimeWeatherFrame.wmoToIconId(it.weatherCode, it.isDay)
            } ?: DashboardTimeWeatherFrame.WeatherIcon.NONE,
            tempC = snap?.tempC ?: 0,
            useFahrenheit = cfg.tempUnit.useFahrenheit,
            use12HourClock = cfg.timeFormat.use12Hour(appContext)
        )
        val hex = frame.joinToString(" ") { "%02x".format(it) }
        Log.i(TAG, "TX 0x06 time+weather (${frame.size}B): $hex")
        return runCatching { g1.sendDashboardTimeWeather(frame) }.getOrDefault(false)
    }

    suspend fun nextPreview(source: NewsFeedSource, forceRefresh: Boolean = false): DashboardNewsService.RotatedHeadline? {
        if (forceRefresh) {
            newsService.refresh(source, force = true)
        }
        return newsService.nextHeadline(source)
    }

    fun peekCurrent(): DashboardNewsService.RotatedHeadline? = newsService.peekCurrent()

    suspend fun nextStock(watchlist: StockWatchlist, forceRefresh: Boolean = false): DashboardStocksService.RotatedQuote? =
        stocksService.nextQuote(watchlist, forceRefresh = forceRefresh)

    fun peekStock(): DashboardStocksService.RotatedQuote? = stocksService.peekCurrent()

    suspend fun sendStockToGlasses(rotated: DashboardStocksService.RotatedQuote): Boolean =
        sendQuickNote(
            title = rotated.quote.quickNoteTitle(rotated.index, rotated.total),
            body = rotated.quote.quickNoteBody()
        )

    private suspend fun rotateNewsOnce(source: NewsFeedSource) {
        var next = newsService.nextCached(source)
        val stale = newsService.isCacheStale(source)
        if (next == null) {
            next = newsService.nextHeadline(source)
        } else if (stale) {
            scope.launch(Dispatchers.IO) { newsService.refresh(source) }
        }
        if (next == null || repository.displayManager.isInNativeMode()) return
        sendHeadlineToGlasses(next)
    }

    private suspend fun rotateStockOnce(watchlist: StockWatchlist) {
        var next = stocksService.nextCached(watchlist)
        val stale = stocksService.isCacheStale(watchlist)
        if (next == null) {
            next = stocksService.nextQuote(watchlist)
        } else if (stale) {
            scope.launch(Dispatchers.IO) { stocksService.refresh(watchlist) }
        }
        if (next == null || repository.displayManager.isInNativeMode()) return
        sendStockToGlasses(next)
    }

    suspend fun sendHeadlineToGlasses(headline: DashboardNewsService.RotatedHeadline): Boolean {
        val title = "${headline.item.source} [${headline.index + 1}/${headline.total}]"
        val body = headline.item.title.trim()
        return sendQuickNote(title = title, body = body)
    }

    private suspend fun sendQuickNote(title: String, body: String): Boolean {
        val g1 = repository.connectedG1 ?: return false
        return sendMutex.withLock {
            val frame = DashboardQuickNoteFrame.buildSet(
                seq = seq++ and 0xFF,
                slot = QUICK_NOTE_SLOT,
                title = title,
                body = body
            )
            val ok = runCatching { g1.sendDashboardQuickNote(frame) }.getOrDefault(false)
            delay(40L)
            runCatching { g1.sendDashboardNudge(DashboardLayoutFrame.nudge(seq++ and 0xFF)) }
            if (ok) {
                hasSeeded = true
                Log.i(TAG, "Sent 0x1E slot=$QUICK_NOTE_SLOT (${frame.size}B): $title — $body")
            } else {
                Log.w(TAG, "0x1E ACK failed for: $title")
            }
            ok
        }
    }

    private fun registerTimeReceiver() {
        if (timeReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(timeChangeReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                appContext.registerReceiver(timeChangeReceiver, filter)
            }
            timeReceiverRegistered = true
        }.onFailure {
            Log.w(TAG, "Failed to register time change receiver: ${it.message}")
        }
    }

    private fun unregisterTimeReceiver() {
        if (!timeReceiverRegistered) return
        runCatching { appContext.unregisterReceiver(timeChangeReceiver) }
        timeReceiverRegistered = false
    }
}
