package com.jstar.g1companion.dashboard

import android.content.Context
import android.util.Log
import com.jstar.g1companion.repository.G1Repository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Writes rotating news headlines directly into the G1's native right-hand Dashboard Quick Note
 * panel (`0x1E` slot 1 — the panel that defaults to "Greeting / No quick note yet"), followed by
 * a `22 05` display nudge.
 *
 * Each look-up (`OpenDashboard`, `0xF5 1E`) rotates to a fresh story inside the real firmware
 * Dashboard without drawing any overlay, and stays out of the way during active native modes.
 */
class HeadUpNewsController(
    context: Context,
    private val repository: G1Repository,
    private val scope: CoroutineScope,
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
    private var activeJob: Job? = null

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

    fun onHeadUp() {
        val cfg = prefs.load()
        if (!cfg.newsEnabled) return
        if (repository.displayManager.isInNativeMode()) {
            Log.d(TAG, "Skipped head-up news rotation (native mode active)")
            return
        }
        if (repository.connectedG1 == null) return

        activeJob?.cancel()
        activeJob = scope.launch(Dispatchers.IO) {
            var next = newsService.nextCached(cfg.newsSource)
            val stale = newsService.isCacheStale(cfg.newsSource)
            if (next == null) {
                next = newsService.nextHeadline(cfg.newsSource)
            } else if (stale) {
                scope.launch(Dispatchers.IO) { newsService.refresh(cfg.newsSource) }
            }
            if (next == null) {
                Log.w(TAG, "No headlines available for ${cfg.newsSource.label}")
                return@launch
            }
            if (repository.displayManager.isInNativeMode()) return@launch
            sendHeadlineToGlasses(next)
        }
    }

    fun onHeadDown() {
        activeJob?.cancel()
        activeJob = null
    }

    fun clearFromGlasses() {
        activeJob?.cancel()
        activeJob = null
        hasSeeded = false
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

    suspend fun nextPreview(source: NewsFeedSource, forceRefresh: Boolean = false): DashboardNewsService.RotatedHeadline? {
        if (forceRefresh) {
            newsService.refresh(source, force = true)
        }
        return newsService.nextHeadline(source)
    }

    fun peekCurrent(): DashboardNewsService.RotatedHeadline? = newsService.peekCurrent()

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
