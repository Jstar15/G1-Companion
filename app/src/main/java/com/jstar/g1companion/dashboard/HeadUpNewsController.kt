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
 * Displays a rotating 5-line Head-Up News Card (`0x4E`) on the G1 lenses whenever the user tilts
 * their head up (`OpenDashboard`, `0xF5 1E`) and cleanly dismisses it when they look back down
 * (`CloseDashboard`, `0xF5 1F`).
 *
 * Stays completely out of the way whenever a native mode (Translate, Transcribe, Companion AI,
 * Teleprompt, Navigate) is active.
 */
class HeadUpNewsController(
    context: Context,
    private val repository: G1Repository,
    private val scope: CoroutineScope,
    private val newsService: DashboardNewsService = DashboardNewsService()
) {
    companion object {
        private const val TAG = "HeadUpNews"
        /** Brief settle delay so the firmware's head-up wake does not overwrite our 0x4E card. */
        private const val HEAD_UP_SETTLE_MS = 140L
    }

    private val prefs = DashboardPrefs(context.applicationContext)
    private val displayMutex = Mutex()
    @Volatile private var isShowingNews: Boolean = false
    private var activeJob: Job? = null

    fun prewarmIfEnabled() {
        val cfg = prefs.load()
        if (!cfg.newsEnabled) return
        scope.launch(Dispatchers.IO) {
            if (newsService.isCacheStale(cfg.newsSource)) {
                newsService.refresh(cfg.newsSource)
            }
        }
    }

    fun onHeadUp() {
        val cfg = prefs.load()
        if (!cfg.newsEnabled) return
        if (repository.displayManager.isInNativeMode()) {
            Log.d(TAG, "Skipped head-up news (native mode active)")
            return
        }
        val g1 = repository.connectedG1 ?: return

        activeJob?.cancel()
        activeJob = scope.launch(Dispatchers.IO) {
            // Grab immediately from cache if ready so look-up feels instant; refresh in background if stale.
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

            delay(HEAD_UP_SETTLE_MS)
            if (repository.displayManager.isInNativeMode()) return@launch

            val lines = DashboardNewsService.formatForGlasses(
                item = next.item,
                index = next.index,
                total = next.total
            )
            displayMutex.withLock {
                if (repository.displayManager.isInNativeMode()) return@withLock
                val ok = runCatching { g1.displayTextPage(lines) }.getOrDefault(false)
                if (ok) {
                    isShowingNews = true
                    Log.i(TAG, "Displayed head-up news [${next.index + 1}/${next.total}]: ${next.item.title}")
                }
            }
        }
    }

    fun onHeadDown() {
        activeJob?.cancel()
        activeJob = null
        if (!isShowingNews) return
        if (repository.displayManager.isInNativeMode()) {
            isShowingNews = false
            return
        }
        val g1 = repository.connectedG1
        isShowingNews = false
        if (g1 == null) return
        scope.launch(Dispatchers.IO) {
            displayMutex.withLock {
                if (repository.displayManager.isInNativeMode()) return@withLock
                runCatching { g1.stopDisplaying() }
                Log.d(TAG, "Dismissed head-up news on look-down")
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
     * Pushes a headline immediately to the connected glasses (used by the "Test on Glasses" button).
     * Returns true if sent to the glasses, false if not connected or failed.
     */
    suspend fun sendHeadlineToGlasses(headline: DashboardNewsService.RotatedHeadline): Boolean {
        val g1 = repository.connectedG1 ?: return false
        val lines = DashboardNewsService.formatForGlasses(
            item = headline.item,
            index = headline.index,
            total = headline.total
        )
        return displayMutex.withLock {
            val ok = runCatching { g1.displayTextPage(lines) }.getOrDefault(false)
            if (ok) isShowingNews = true
            ok
        }
    }
}
