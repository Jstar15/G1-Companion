package com.jstar.g1companion.dashboard

import android.content.Context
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
 * Drives all three Dashboard widgets natively inside the G1's right-hand `0x1E` Quick Note panel:
 * - [DashboardWidget.WEATHER]: live local weather (Open-Meteo, GPS + city reverse geocode)
 * - [DashboardWidget.NEWS]: rotating live headlines (BBC / Hacker News / Bangkok Post)
 * - [DashboardWidget.STOCKS]: rotating live quotes (Yahoo Finance, no key)
 *
 * Supports optional auto-change timer for both News and Stocks, rotates on every look-up
 * (`OpenDashboard`), and stays completely out of the way during Translate, Transcribe, AI,
 * Teleprompt, or Navigate.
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
    }

    private val prefs = DashboardPrefs(context.applicationContext)
    private val sendMutex = Mutex()
    private var seq: Int = 0x40
    @Volatile private var hasSeeded: Boolean = false
    private var activeJob: Job? = null
    private var autoRotateJob: Job? = null

    fun onConnectedChanged(connected: Boolean) {
        if (!connected) {
            autoRotateJob?.cancel()
            autoRotateJob = null
            return
        }
        prewarmIfEnabled()
        syncAutoRotate()
    }

    fun prewarmIfEnabled() {
        val cfg = prefs.load()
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
            DashboardWidget.WEATHER -> scope.launch(Dispatchers.IO) {
                val snap = weatherService.fetchWeather(force = false)
                if (snap != null && !repository.displayManager.isInNativeMode()) {
                    sendWeatherToGlasses(snap)
                }
            }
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

    /** Starts or stops the background auto-cycle timer for News or Stocks. */
    fun syncAutoRotate() {
        autoRotateJob?.cancel()
        autoRotateJob = null
        val cfg = prefs.load()
        val intervalSec = cfg.newsRotation.seconds
        val canCycle = cfg.newsEnabled || cfg.stocksEnabled
        if (!canCycle || intervalSec <= 0 || repository.connectedG1 == null) return

        autoRotateJob = scope.launch(Dispatchers.IO) {
            Log.i(TAG, "Auto-rotate ${cfg.widget.label} timer started (every ${intervalSec}s)")
            while (isActive && repository.connectedG1 != null) {
                delay(intervalSec * 1_000L)
                val latest = prefs.load()
                if (latest.newsRotation.seconds <= 0) break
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
        val cfg = prefs.load()
        if (repository.connectedG1 == null) return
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
                    val snap = weatherService.fetchWeather(force = false) ?: return@launch
                    if (repository.displayManager.isInNativeMode()) return@launch
                    sendWeatherToGlasses(snap)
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

    suspend fun sendWeatherToGlasses(snapshot: WeatherSnapshot): Boolean =
        sendQuickNote(title = snapshot.quickNoteTitle(), body = snapshot.quickNoteBody())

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
}
