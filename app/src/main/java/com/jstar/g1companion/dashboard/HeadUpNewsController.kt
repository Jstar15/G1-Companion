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
 * Drives the active Dashboard widget on the G1 glasses:
 * - [DashboardWidget.WEATHER]: writes live local weather (Open-Meteo, no key) into the native
 *   right-hand `0x1E` panel on connect and refreshes when stale on look-up.
 * - [DashboardWidget.NEWS]: writes rotating headlines into the native right-hand `0x1E` panel on
 *   look-up and optionally on a configurable timer.
 * - [DashboardWidget.MAP]: renders a 576x136 Dashboard BMP (clock/date on left, live heading-up
 *   GPS street mini-map on right) via `displayBitmap` on look-up (`OpenDashboard`) and dismisses
 *   it cleanly on look-down (`CloseDashboard`).
 *
 * Always stays out of the way whenever Translate, Transcribe, AI, Teleprompt, or Navigate is active.
 */
class HeadUpNewsController(
    context: Context,
    private val repository: G1Repository,
    private val scope: CoroutineScope,
    private val onShowMapGlance: suspend () -> Boolean = { false },
    private val isActiveNavigationRunning: () -> Boolean = { false },
    private val newsService: DashboardNewsService = DashboardNewsService(),
    private val weatherService: DashboardWeatherService = DashboardWeatherService(context.applicationContext)
) {
    companion object {
        private const val TAG = "HeadUpNews"
        private const val QUICK_NOTE_SLOT = DashboardQuickNoteFrame.DEFAULT_SLOT
    }

    private val prefs = DashboardPrefs(context.applicationContext)
    private val sendMutex = Mutex()
    private var seq: Int = 0x40
    @Volatile private var hasSeeded: Boolean = false
    @Volatile private var isShowingMapGlance: Boolean = false
    private var activeJob: Job? = null
    private var autoRotateJob: Job? = null

    fun onConnectedChanged(connected: Boolean) {
        if (!connected) {
            autoRotateJob?.cancel()
            autoRotateJob = null
            isShowingMapGlance = false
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
            DashboardWidget.MAP -> Unit
        }
    }

    /** Starts or stops the background auto-cycle timer according to the saved Dashboard config. */
    fun syncAutoRotate() {
        autoRotateJob?.cancel()
        autoRotateJob = null
        val cfg = prefs.load()
        val intervalSec = cfg.newsRotation.seconds
        if (!cfg.newsEnabled || intervalSec <= 0 || repository.connectedG1 == null) return

        autoRotateJob = scope.launch(Dispatchers.IO) {
            Log.i(TAG, "Auto-rotate news timer started (every ${intervalSec}s, source=${cfg.newsSource.label})")
            while (isActive && repository.connectedG1 != null) {
                delay(intervalSec * 1_000L)
                val latest = prefs.load()
                if (!latest.newsEnabled || latest.newsRotation.seconds <= 0) break
                if (repository.displayManager.isInNativeMode()) continue
                rotateNewsOnce(latest.newsSource)
            }
        }
    }

    fun onHeadUp() {
        val cfg = prefs.load()
        if (repository.connectedG1 == null) return
        if (repository.displayManager.isInNativeMode() && !isShowingMapGlance) {
            Log.d(TAG, "Skipped head-up widget (native mode active)")
            return
        }

        when (cfg.widget) {
            DashboardWidget.NEWS -> {
                activeJob?.cancel()
                activeJob = scope.launch(Dispatchers.IO) {
                    rotateNewsOnce(cfg.newsSource)
                }
            }
            DashboardWidget.WEATHER -> {
                activeJob?.cancel()
                activeJob = scope.launch(Dispatchers.IO) {
                    val snap = weatherService.fetchWeather(force = false) ?: return@launch
                    if (repository.displayManager.isInNativeMode()) return@launch
                    sendWeatherToGlasses(snap)
                }
            }
            DashboardWidget.MAP -> {
                activeJob?.cancel()
                activeJob = scope.launch(Dispatchers.IO) {
                    delay(180L)
                    if (repository.displayManager.isInNativeMode() && !isShowingMapGlance) return@launch
                    val ok = sendMutex.withLock {
                        runCatching { onShowMapGlance() }.getOrDefault(false)
                    }
                    if (ok) {
                        isShowingMapGlance = true
                        Log.i(TAG, "Displayed 576x136 Dashboard Map BMP on look-up")
                    }
                }
            }
        }
    }

    fun onHeadDown() {
        activeJob?.cancel()
        activeJob = null
        if (isShowingMapGlance) {
            isShowingMapGlance = false
            val g1 = repository.connectedG1 ?: return
            if (!isActiveNavigationRunning() && !repository.displayManager.isInNativeMode()) {
                scope.launch(Dispatchers.IO) {
                    sendMutex.withLock {
                        runCatching { g1.stopDisplaying() }
                        Log.d(TAG, "Dismissed Dashboard Map BMP on look-down")
                    }
                }
            }
        }
    }

    fun clearFromGlasses() {
        activeJob?.cancel()
        activeJob = null
        autoRotateJob?.cancel()
        autoRotateJob = null
        hasSeeded = false
        val g1 = repository.connectedG1 ?: return
        scope.launch(Dispatchers.IO) {
            sendMutex.withLock {
                if (isShowingMapGlance) {
                    isShowingMapGlance = false
                    runCatching { g1.stopDisplaying() }
                }
                val frame = DashboardQuickNoteFrame.buildClear(seq = seq++ and 0xFF, slot = QUICK_NOTE_SLOT)
                runCatching { g1.sendDashboardQuickNote(frame) }
                delay(40L)
                runCatching { g1.sendDashboardNudge(DashboardLayoutFrame.nudge(seq++ and 0xFF)) }
            }
        }
    }

    suspend fun triggerMapTest(): Boolean {
        val ok = sendMutex.withLock {
            runCatching { onShowMapGlance() }.getOrDefault(false)
        }
        if (ok) isShowingMapGlance = true
        return ok
    }

    suspend fun fetchWeather(force: Boolean = false): WeatherSnapshot? =
        weatherService.fetchWeather(force = force)

    fun peekWeather(): WeatherSnapshot? = weatherService.peekCached()

    suspend fun sendWeatherToGlasses(snapshot: WeatherSnapshot): Boolean {
        return sendQuickNote(
            title = snapshot.quickNoteTitle(),
            body = snapshot.quickNoteBody()
        )
    }

    suspend fun nextPreview(source: NewsFeedSource, forceRefresh: Boolean = false): DashboardNewsService.RotatedHeadline? {
        if (forceRefresh) {
            newsService.refresh(source, force = true)
        }
        return newsService.nextHeadline(source)
    }

    fun peekCurrent(): DashboardNewsService.RotatedHeadline? = newsService.peekCurrent()

    private suspend fun rotateNewsOnce(source: NewsFeedSource) {
        var next = newsService.nextCached(source)
        val stale = newsService.isCacheStale(source)
        if (next == null) {
            next = newsService.nextHeadline(source)
        } else if (stale) {
            scope.launch(Dispatchers.IO) { newsService.refresh(source) }
        }
        if (next == null) {
            Log.w(TAG, "No headlines available for ${source.label}")
            return
        }
        if (repository.displayManager.isInNativeMode()) return
        sendHeadlineToGlasses(next)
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
