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
 * Feeds rotating news headlines into the G1's native right-hand Dashboard notification panel
 * via `0x4B` ([com.jstar.g1companion.core.G1.sendNotification]) and `0x4C`
 * ([com.jstar.g1companion.core.G1.clearNotification]).
 *
 * Keeps only one active news notification on the glasses at a time (clearing the previous `msg_id`
 * before sending the next) so headlines never pile up. Each look-up (`OpenDashboard`, `0xF5 1E`)
 * rotates to a fresh story inside the real firmware Dashboard without drawing any overlay.
 */
class HeadUpNewsController(
    context: Context,
    private val repository: G1Repository,
    private val scope: CoroutineScope,
    private val newsService: DashboardNewsService = DashboardNewsService()
) {
    companion object {
        private const val TAG = "HeadUpNews"
        private const val NEWS_APP_ID = "com.jstar.g1companion.news"
        private const val BASE_MSG_ID = 910_000
        private const val MAX_TITLE_CHARS = 34
        private const val MAX_BODY_CHARS = 140
    }

    private val prefs = DashboardPrefs(context.applicationContext)
    private val sendMutex = Mutex()
    @Volatile private var lastMsgId: Int? = null
    private var nextMsgSeq: Int = 0
    private var activeJob: Job? = null

    fun prewarmIfEnabled() {
        val cfg = prefs.load()
        if (!cfg.newsEnabled) return
        scope.launch(Dispatchers.IO) {
            if (newsService.isCacheStale(cfg.newsSource)) {
                newsService.refresh(cfg.newsSource)
            }
            // Seed the first headline into the Dashboard notification panel so it is already
            // waiting on the right-hand side the first time the user looks up.
            if (lastMsgId == null && !repository.displayManager.isInNativeMode()) {
                newsService.nextCached(cfg.newsSource)?.let { sendHeadlineToGlasses(it) }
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
        // Nothing to clear on look-down: the notification stays natively inside the firmware
        // Dashboard's right-hand panel until the next look-up replaces it.
        activeJob?.cancel()
        activeJob = null
    }

    fun clearFromGlasses() {
        activeJob?.cancel()
        activeJob = null
        val prevId = lastMsgId ?: return
        lastMsgId = null
        val g1 = repository.connectedG1 ?: return
        scope.launch(Dispatchers.IO) {
            sendMutex.withLock {
                runCatching { g1.clearNotification(prevId) }
                Log.d(TAG, "Cleared news notification msgId=$prevId")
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
     * Replaces the single news notification in the G1's native right-hand Dashboard panel (`0x4B`).
     */
    suspend fun sendHeadlineToGlasses(headline: DashboardNewsService.RotatedHeadline): Boolean {
        val g1 = repository.connectedG1 ?: return false
        val title = "${headline.item.source} [${headline.index + 1}/${headline.total}]"
            .take(MAX_TITLE_CHARS)
        val body = buildString {
            append(headline.item.title.trim())
            val summary = headline.item.summary.trim()
            if (summary.isNotEmpty() && !summary.equals(headline.item.title.trim(), ignoreCase = true) && length < 90) {
                append(" — ")
                append(summary)
            }
        }.take(MAX_BODY_CHARS)

        return sendMutex.withLock {
            val prevId = lastMsgId
            if (prevId != null) {
                runCatching { g1.clearNotification(prevId) }
                delay(40L)
            }
            val msgId = BASE_MSG_ID + (nextMsgSeq++ % 1000)
            val ok = runCatching {
                g1.sendNotification(
                    msgId = msgId,
                    title = title,
                    message = body,
                    appIdentifier = NEWS_APP_ID,
                    displayName = headline.item.source
                )
            }.getOrDefault(false)
            if (ok) {
                lastMsgId = msgId
                Log.i(TAG, "Sent Dashboard news notification msgId=$msgId: $title — ${headline.item.title}")
            }
            ok
        }
    }
}
