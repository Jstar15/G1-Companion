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
 * Drives the Dashboard widget on the G1 glasses:
 * - [DashboardWidget.NEWS]: writes rotating headlines into the native right-hand Quick Note panel
 *   (`0x1E` slot 1 + `22 05` nudge) on look-up and optionally on a configurable timer.
 * - [DashboardWidget.MAP]: shows a live heading-up GPS mini-map glance on look-up (`OpenDashboard`)
 *   and cleanly dismisses it on look-down (`CloseDashboard`).
 * - [DashboardWidget.QUICK_NOTE]: leaves the firmware's default Quick Note panel untouched.
 *
 * Always stays out of the way whenever a real native mode (Translate, Transcribe, AI, Teleprompt,
 * or active Navigate) is running.
 */
class HeadUpNewsController(
    context: Context,
    private val repository: G1Repository,
    private val scope: CoroutineScope,
    private val onShowMapGlance: suspend () -> Boolean = { false },
    private val isActiveNavigationRunning: () -> Boolean = { false },
    private val newsService: DashboardNewsService = DashboardNewsService()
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
        if (!cfg.newsEnabled) return
        scope.launch(Dispatchers.IO) {
            if (newsService.isCacheStale(cfg.newsSource)) {
                newsService.refresh(cfg.newsSource)
            }
            if (!hasSeeded && !repository.displayManager.isInNativeMode()) {
                newsService.nextCached(cfg.newsSource)?.let {
                    if (sendHeadlineToGlasses(it)) hasSeeded = true
                }
            }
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
            DashboardWidget.MAP -> {
                activeJob?.cancel()
                activeJob = scope.launch(Dispatchers.IO) {
                    delay(120L)
                    if (repository.displayManager.isInNativeMode() && !isShowingMapGlance) return@launch
                    val ok = runCatching { onShowMapGlance() }.getOrDefault(false)
                    if (ok) {
                        isShowingMapGlance = true
                        Log.i(TAG, "Displayed Dashboard Map glance on look-up")
                    }
                }
            }
            DashboardWidget.QUICK_NOTE -> Unit
        }
    }

    fun onHeadDown() {
        activeJob?.cancel()
        activeJob = null
        if (isShowingMapGlance) {
            isShowingMapGlance = false
            if (!isActiveNavigationRunning() && repository.displayManager.isNavigateModeActive()) {
                repository.displayManager.stopNativeMode()
                Log.d(TAG, "Dismissed Dashboard Map glance on look-down")
            }
        }
    }

    fun clearFromGlasses() {
        activeJob?.cancel()
        activeJob = null
        autoRotateJob?.cancel()
        autoRotateJob = null
        hasSeeded = false
        if (isShowingMapGlance && !isActiveNavigationRunning() && repository.displayManager.isNavigateModeActive()) {
            isShowingMapGlance = false
            repository.displayManager.stopNativeMode()
        }
        val g1 = repository.connectedG1 ?: return
        scope.launch(Dispatchers.IO) {
            sendMutex.withLock {
                val frame = DashboardQuickNoteFrame.buildClear(seq = seq++ and 0xFF, slot = QUICK_NOTE_SLOT)
                runCatching { g1.sendDashboardQuickNote(frame) }
                delay(40L)
                runCatching { g1.sendDashboardNudge(DashboardLayoutFrame.nudge(seq++ and 0xFF)) }
                Log.d(TAG, "Cleared Dashboard Quick Note slot $QUICK_NOTE_SLOT")
            }
        }
    }

    suspend fun triggerMapTest(): Boolean {
        val ok = runCatching { onShowMapGlance() }.getOrDefault(false)
        if (ok) isShowingMapGlance = true
        return ok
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

    /**
     * Writes the headline into the G1's native right-hand Quick Note panel (`0x1E` slot 1)
     * and nudges the dashboard (`22 05`) to repaint.
     */
    suspend fun sendHeadlineToGlasses(headline: DashboardNewsService.RotatedHeadline): Boolean {
        val g1 = repository.connectedG1 ?: return false
        val title = "${headline.item.source} [${headline.index + 1}/${headline.total}]"
        val body = headline.item.title.trim()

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
                Log.i(TAG, "Sent 0x1E Quick Note slot=$QUICK_NOTE_SLOT (${frame.size}B): $title — $body")
            } else {
                Log.w(TAG, "0x1E Quick Note ACK failed for: $title")
            }
            ok
        }
    }
}
