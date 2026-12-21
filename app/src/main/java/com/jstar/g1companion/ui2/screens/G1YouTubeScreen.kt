package com.jstar.g1companion.ui2.screens

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jstar.g1companion.core.G1Event
import com.jstar.g1companion.core.TeleprompterModeWire
import com.jstar.g1companion.repository.G1Repository
import com.jstar.g1companion.service.YouTubePlaybackService
import com.jstar.g1companion.ui2.components.G1Icon
import com.jstar.g1companion.ui2.components.G1PrimaryAction
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.data.TelepromptLayout
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type
import com.jstar.g1companion.youtube.YouTubeCaptionTrack
import com.jstar.g1companion.youtube.YouTubeCue
import com.jstar.g1companion.youtube.YouTubeInnerTubeClient
import com.jstar.g1companion.youtube.YouTubeParsers
import com.jstar.g1companion.youtube.YouTubePreferences
import com.jstar.g1companion.youtube.YouTubeReaderSettings
import com.jstar.g1companion.youtube.YouTubeRecentEntry
import com.jstar.g1companion.youtube.YouTubeVideo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

private const val TAG = "G1YouTube"
private val QUICK_TOPICS = listOf(
    "Marcus Aurelius Meditations audiobook",
    "History podcast full episode",
    "TED talk science",
    "Stoicism audiobook"
)

/**
 * Key-free YouTube caption reader route:
 * - Search YouTube via InnerTube (with Load More pagination + Recent resume list)
 * - Fetch timestamped captions and stream them to the G1 glasses via native FW 1.6.6 `0x09/0x24/0x25`
 * - Supports live speed (`0.5x..2.5x`), optical width centering, cue seek/skip, temple TouchBar
 *   stepping, and pocket-locked background playback via [YouTubePlaybackService].
 */
@Composable
fun G1YouTubeRoute(
    repository: G1Repository,
    isConnected: Boolean,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val client = remember { YouTubeInnerTubeClient() }
    // Captions are cached on disk so a video opened once works again with no network.
    val transcriptCache = remember {
        com.jstar.g1companion.youtube.YouTubeTranscriptCache(java.io.File(context.filesDir, "youtube_transcripts"))
    }
    val scope = rememberCoroutineScope()
    val cleanupScope = remember { CoroutineScope(SupervisorJob() + Dispatchers.Default) }

    var settings by remember { mutableStateOf(YouTubePreferences.loadSettings(context)) }
    var recents by remember { mutableStateOf(YouTubePreferences.loadRecents(context)) }

    // Search state
    var query by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<YouTubeVideo>>(emptyList()) }
    var continuationToken by remember { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }

    // Player / Transcript state
    var selectedVideo by remember { mutableStateOf<YouTubeVideo?>(null) }
    var tracks by remember { mutableStateOf<List<YouTubeCaptionTrack>>(emptyList()) }
    var activeTrack by remember { mutableStateOf<YouTubeCaptionTrack?>(null) }
    var rawCues by remember { mutableStateOf<List<YouTubeCue>>(emptyList()) }
    val cues = remember(rawCues, settings.charsPerLine) {
        YouTubeParsers.paginateCuesForLens(rawCues, settings.charsPerLine, maxLinesPerPage = 4)
    }
    var loadingTranscript by remember { mutableStateOf(false) }
    var transcriptError by remember { mutableStateOf<String?>(null) }

    var currentCueIndex by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    var paused by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }

    var playbackJob by remember { mutableStateOf<Job?>(null) }
    var dashboardRestoreJob by remember { mutableStateOf<Job?>(null) }

    fun persistSettings(updated: YouTubeReaderSettings) {
        settings = updated
        YouTubePreferences.saveSettings(context, updated)
    }

    fun saveProgressNow() {
        val video = selectedVideo ?: return
        val list = cues
        if (list.isEmpty()) return
        val curMs = list.getOrNull(currentCueIndex)?.startMs ?: 0L
        val last = list.last()
        val totalMs = last.startMs + last.durationMs
        YouTubePreferences.saveRecentProgress(context, video, curMs, totalMs)
        recents = YouTubePreferences.loadRecents(context)
    }

    fun pushCueToGlasses(index: Int) {
        val list = cues
        val cue = list.getOrNull(index) ?: return
        val window = YouTubeParsers.formatCueForLens(cue, settings.charsPerLine)
        val pct = TelepromptLayout.progressPercent(index, list.size)
        repository.displayManager.enqueueNativeTelepromptWindow(
            windowText = window,
            manual = false,
            progressPercent = pct
        )
    }

    fun stopPlayback() {
        val wasPlaying = playing || playbackJob != null
        playbackJob?.cancel()
        playbackJob = null
        playing = false
        paused = false
        YouTubePlaybackService.stop(context)
        saveProgressNow()
        if (wasPlaying) {
            dashboardRestoreJob?.cancel()
            dashboardRestoreJob = cleanupScope.launch {
                runCatching { repository.displayManager.stopNativeTelepromptMode() }
                delay(180L)
                if (!playing && !repository.displayManager.isTelepromptModeActive()) {
                    runCatching {
                        repository.dashboardController.applyDashboardModeAndSettings(includeClockSync = false)
                    }
                }
            }
        }
    }

    fun startPlayback(fromIndex: Int = currentCueIndex) {
        val video = selectedVideo ?: return
        val list = cues
        if (list.isEmpty()) return
        dashboardRestoreJob?.cancel()
        dashboardRestoreJob = null
        playbackJob?.cancel()

        val startIdx = if (fromIndex >= list.lastIndex && list.size > 1) 0 else fromIndex.coerceIn(0, list.lastIndex)
        currentCueIndex = startIdx
        paused = false
        playing = true

        if (settings.pocketLockEnabled) {
            YouTubePlaybackService.start(context, video.title)
        }

        playbackJob = scope.launch {
            val firstCue = list[startIdx]
            val firstWindow = YouTubeParsers.formatCueForLens(firstCue, settings.charsPerLine)
            val firstPct = TelepromptLayout.progressPercent(startIdx, list.size)

            if (repository.connectedG1 != null) {
                val ok = withContext(Dispatchers.IO) {
                    repository.displayManager.startNativeTelepromptMode(
                        windowText = firstWindow,
                        mode = TeleprompterModeWire.AUTO,
                        progressPercent = firstPct
                    )
                }
                Log.i(TAG, "YouTube native stream started: video=${video.videoId} cues=${list.size} idx=$startIdx ok=$ok")
            }

            while (isActive && playing) {
                val idx = currentCueIndex
                val holdMs = YouTubeParsers.holdMillisForCue(list, idx, settings.speedMultiplier)
                // Slice sleep into 200ms ticks so live speed changes, pauses, and seeks react promptly
                var waited = 0L
                while (waited < holdMs && isActive && playing) {
                    delay(200L)
                    if (!paused) {
                        // Recompute target hold dynamically if user moved the speed slider mid-cue
                        val dynamicHold = YouTubeParsers.holdMillisForCue(list, currentCueIndex, settings.speedMultiplier)
                        waited += 200L
                        if (currentCueIndex != idx) break
                        if (waited >= dynamicHold) break
                    }
                }
                if (!isActive || !playing) break
                if (paused) continue
                if (currentCueIndex != idx) {
                    // User manually jumped/seeked during the hold; continue from the new cue
                    continue
                }
                val next = idx + 1
                if (next > list.lastIndex) {
                    saveProgressNow()
                    break
                }
                currentCueIndex = next
                if (next % 5 == 0) saveProgressNow()
                if (repository.connectedG1 != null) {
                    pushCueToGlasses(next)
                }
            }

            if (playing) {
                stopPlayback()
            }
        }
    }

    fun seekToIndex(newIndex: Int) {
        val list = cues
        if (list.isEmpty()) return
        val clamped = newIndex.coerceIn(0, list.lastIndex)
        currentCueIndex = clamped
        if (playing && repository.connectedG1 != null) {
            pushCueToGlasses(clamped)
        }
        saveProgressNow()
    }

    fun skipSeconds(deltaSeconds: Int) {
        val list = cues
        if (list.isEmpty()) return
        val curMs = list.getOrNull(currentCueIndex)?.startMs ?: 0L
        val targetMs = (curMs + deltaSeconds * 1_000L).coerceAtLeast(0L)
        val targetIdx = YouTubeParsers.cueIndexAt(list, targetMs)
        // Ensure a skip always moves at least 1 cue in the requested direction when possible
        val finalIdx = when {
            deltaSeconds > 0 && targetIdx <= currentCueIndex -> (currentCueIndex + 1).coerceAtMost(list.lastIndex)
            deltaSeconds < 0 && targetIdx >= currentCueIndex -> (currentCueIndex - 1).coerceAtLeast(0)
            else -> targetIdx
        }
        seekToIndex(finalIdx)
    }

    fun loadTrack(track: YouTubeCaptionTrack, restoreSavedPosition: Boolean) {
        val video = selectedVideo ?: return
        activeTrack = track
        loadingTranscript = true
        transcriptError = null
        scope.launch {
            val res = transcriptCache.loadCues(video.videoId, track)?.let { Result.success(it) }
                ?: client.fetchTranscript(track).also { r ->
                    r.getOrNull()?.let { transcriptCache.saveCues(video.videoId, track, it) }
                }
            loadingTranscript = false
            res.onSuccess { loaded ->
                rawCues = loaded
                val paged = YouTubeParsers.paginateCuesForLens(loaded, settings.charsPerLine, maxLinesPerPage = 4)
                if (paged.isEmpty()) {
                    transcriptError = "Caption track is empty."
                } else {
                    val savedMs = if (restoreSavedPosition) YouTubePreferences.savedPositionFor(context, video.videoId) else 0L
                    currentCueIndex = if (savedMs > 0L) YouTubeParsers.cueIndexAt(paged, savedMs) else 0
                }
            }.onFailure { err ->
                transcriptError = err.message ?: "Failed to load transcript."
            }
        }
    }

    fun openVideo(video: YouTubeVideo) {
        stopPlayback()
        selectedVideo = video
        tracks = emptyList()
        activeTrack = null
        rawCues = emptyList()
        currentCueIndex = 0
        transcriptError = null
        loadingTranscript = true
        scope.launch {
            val deviceLang = Locale.getDefault().language.ifBlank { "en" }
            // Cache first: a video whose captions are already on the phone opens instantly and offline.
            val cachedTracks = transcriptCache.loadTracks(video.videoId)
            val cachedBest = cachedTracks?.let { YouTubeParsers.selectBestTrack(it, deviceLang) }
            if (cachedTracks != null && cachedBest != null &&
                transcriptCache.loadCues(video.videoId, cachedBest) != null
            ) {
                tracks = cachedTracks
                loadTrack(cachedBest, restoreSavedPosition = true)
                return@launch
            }
            val res = client.fetchCaptionTracks(video.videoId)
            res.onSuccess { foundTracks ->
                if (foundTracks.isNotEmpty()) transcriptCache.saveTracks(video.videoId, foundTracks)
                tracks = foundTracks
                val best = YouTubeParsers.selectBestTrack(foundTracks, Locale.getDefault().language.ifBlank { "en" })
                if (best == null) {
                    loadingTranscript = false
                    transcriptError = "No captions/transcript available for this video."
                } else {
                    loadTrack(best, restoreSavedPosition = true)
                }
            }.onFailure { err ->
                loadingTranscript = false
                transcriptError = (err.message ?: "Could not fetch video captions.") +
                    " These captions are not saved on the phone yet, so open the video once while online."
            }
        }
    }

    fun runSearch(q: String) {
        val trimmed = q.trim()
        if (trimmed.isEmpty()) return
        query = trimmed
        searching = true
        searchError = null
        continuationToken = null
        scope.launch {
            val res = client.search(trimmed)
            searching = false
            res.onSuccess { page ->
                searchResults = page.videos
                continuationToken = page.continuationToken
                if (page.videos.isEmpty()) searchError = "No videos found for \"$trimmed\"."
            }.onFailure { err ->
                searchError = err.message ?: "YouTube search failed."
            }
        }
    }

    fun loadMore() {
        val token = continuationToken ?: return
        if (loadingMore) return
        loadingMore = true
        scope.launch {
            val res = client.search(query, continuationToken = token)
            loadingMore = false
            res.onSuccess { page ->
                val seen = searchResults.mapTo(HashSet()) { it.videoId }
                val fresh = page.videos.filter { seen.add(it.videoId) }
                searchResults = searchResults + fresh
                continuationToken = page.continuationToken
            }
        }
    }

    // G1 temple TouchBar taps step back / forward one cue while playing
    LaunchedEffect(playing, isConnected) {
        if (!playing || !isConnected) return@LaunchedEffect
        val g1 = repository.connectedG1 ?: return@LaunchedEffect
        launch {
            g1.leftDeviceEvents.collect { ev ->
                if (playing && ev is G1Event.TouchpadSingleTap) {
                    seekToIndex(currentCueIndex - 1)
                }
            }
        }
        launch {
            g1.rightDeviceEvents.collect { ev ->
                if (playing && ev is G1Event.TouchpadSingleTap) {
                    seekToIndex(currentCueIndex + 1)
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            stopPlayback()
        }
    }

    val video = selectedVideo
    if (video != null) {
        BackHandler {
            if (showSettings) {
                showSettings = false
            } else {
                stopPlayback()
                selectedVideo = null
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            YouTubeReaderPlayerScreen(
                video = video,
                cues = cues,
                activeTrack = activeTrack,
                tracksCount = tracks.size,
                loading = loadingTranscript,
                error = transcriptError,
                currentCueIndex = currentCueIndex,
                isPlaying = playing,
                isPaused = paused,
                isConnected = isConnected,
                settings = settings,
                onRetry = { openVideo(video) },
                onPlay = { startPlayback(currentCueIndex) },
                onTogglePause = {
                    if (!playing) return@YouTubeReaderPlayerScreen
                    val nextPaused = !paused
                    paused = nextPaused
                    scope.launch(Dispatchers.IO) {
                        repository.displayManager.setNativeTelepromptPaused(nextPaused)
                    }
                },
                onStop = { stopPlayback() },
                onSeekCue = { seekToIndex(it) },
                onSkipSeconds = { skipSeconds(it) },
                onTogglePocketLock = {
                    val next = !settings.pocketLockEnabled
                    persistSettings(settings.copy(pocketLockEnabled = next))
                    if (playing) {
                        if (next) YouTubePlaybackService.start(context, video.title)
                        else YouTubePlaybackService.stop(context)
                    }
                },
                onOpenSettings = { showSettings = true },
                onBack = {
                    stopPlayback()
                    selectedVideo = null
                }
            )

            if (showSettings) {
                YouTubeSettingsSheet(
                    settings = settings,
                    tracks = tracks,
                    activeTrack = activeTrack,
                    onChange = { updated ->
                        val prevPosMs = cues.getOrNull(currentCueIndex)?.startMs ?: 0L
                        val charsChanged = updated.charsPerLine != settings.charsPerLine
                        persistSettings(updated)
                        val targetList = if (charsChanged && rawCues.isNotEmpty()) {
                            YouTubeParsers.paginateCuesForLens(rawCues, updated.charsPerLine, maxLinesPerPage = 4)
                        } else cues
                        if (charsChanged && targetList.isNotEmpty()) {
                            currentCueIndex = YouTubeParsers.cueIndexAt(targetList, prevPosMs)
                        }
                        if (playing && repository.connectedG1 != null) {
                            val cue = targetList.getOrNull(currentCueIndex)
                            if (cue != null) {
                                val window = YouTubeParsers.formatCueForLens(cue, updated.charsPerLine)
                                val pct = TelepromptLayout.progressPercent(currentCueIndex, targetList.size)
                                repository.displayManager.enqueueNativeTelepromptWindow(
                                    windowText = window,
                                    manual = false,
                                    progressPercent = pct
                                )
                            }
                        }
                    },
                    onSelectTrack = { track ->
                        showSettings = false
                        val wasPlaying = playing
                        if (wasPlaying) stopPlayback()
                        loadTrack(track, restoreSavedPosition = false)
                    },
                    onDone = { showSettings = false }
                )
            }
        }
    } else {
        YouTubeSearchScreen(
            query = query,
            onQueryChange = { query = it },
            onSearch = { runSearch(it) },
            results = searchResults,
            recents = recents,
            offlineIds = recents.map { it.video.videoId }.filter { transcriptCache.hasCached(it) }.toSet(),
            onDeleteRecent = { video ->
                transcriptCache.delete(video.videoId)
                YouTubePreferences.removeRecent(context, video.videoId)
                recents = YouTubePreferences.loadRecents(context)
            },
            searching = searching,
            loadingMore = loadingMore,
            hasMore = continuationToken != null,
            error = searchError,
            onLoadMore = { loadMore() },
            onSelectVideo = { openVideo(it) },
            onBack = onBack
        )
    }
}

@Composable
private fun YouTubeSearchScreen(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: (String) -> Unit,
    results: List<YouTubeVideo>,
    recents: List<YouTubeRecentEntry>,
    offlineIds: Set<String> = emptySet(),
    onDeleteRecent: (YouTubeVideo) -> Unit = {},
    searching: Boolean,
    loadingMore: Boolean,
    hasMore: Boolean,
    error: String?,
    onLoadMore: () -> Unit,
    onSelectVideo: (YouTubeVideo) -> Unit,
    onBack: () -> Unit
) {
    G1Theme {
        G1Scaffold(title = "YouTube", onBack = onBack) { modifier ->
            Column(modifier = modifier.fillMaxSize()) {
                Text(
                    text = "Search any YouTube video or audiobook and stream its timestamped transcript directly to your G1 glasses.",
                    style = G1Type.RowValue,
                    color = G1Colors.TextSecondary,
                    modifier = Modifier.padding(top = 6.dp, bottom = 14.dp)
                )

                // Search input card
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = G1Type.RowLabel.copy(color = G1Colors.TextPrimary),
                        cursorBrush = SolidColor(G1Colors.TextBright),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { onSearch(query) }),
                        modifier = Modifier.weight(1f),
                        decorationBox = { inner ->
                            if (query.isEmpty()) {
                                Text(
                                    text = "Search videos, audiobooks, talks\u2026",
                                    style = G1Type.RowLabel,
                                    color = G1Colors.TextDim
                                )
                            }
                            inner()
                        }
                    )
                    if (query.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .g1Pressable { onQueryChange("") },
                            contentAlignment = Alignment.Center
                        ) {
                            G1Icon("icon_close", Modifier.size(16.dp), G1Colors.TextSecondary)
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .background(G1Colors.SelectedSegment, RoundedCornerShape(10.dp))
                            .g1Pressable(enabled = query.isNotBlank() && !searching) { onSearch(query) }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Search", style = G1Type.RowValue, color = G1Colors.TextPrimary)
                    }
                }

                Spacer(Modifier.height(12.dp))

                // Quick topic chips when no results yet
                if (results.isEmpty() && !searching) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(bottom = 12.dp)
                    ) {
                        items(QUICK_TOPICS) { topic ->
                            Box(
                                modifier = Modifier
                                    .background(G1Colors.Surface, RoundedCornerShape(18.dp))
                                    .g1Pressable { onSearch(topic) }
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Text(topic, style = G1Type.MetricCaption, color = G1Colors.TextSecondary)
                            }
                        }
                    }
                }

                if (searching) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(
                                color = G1Colors.TextPrimary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(28.dp)
                            )
                            Spacer(Modifier.height(12.dp))
                            Text("Searching YouTube\u2026", style = G1Type.RowValue, color = G1Colors.TextSecondary)
                        }
                    }
                } else if (error != null && results.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(error, style = G1Type.RowValue, color = G1Colors.TextSecondary)
                    }
                } else if (results.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        items(results, key = { it.videoId }) { video ->
                            YouTubeVideoCard(
                                video = video,
                                resumeLabel = null,
                                onClick = { onSelectVideo(video) }
                            )
                        }
                        if (hasMore) {
                            item("load_more") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp)
                                        .height(48.dp)
                                        .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.ButtonRadius))
                                        .g1Pressable(enabled = !loadingMore, onClick = onLoadMore),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (loadingMore) "Loading more\u2026" else "Load more",
                                        style = G1Type.RowValue,
                                        color = G1Colors.TextPrimary
                                    )
                                }
                            }
                        }
                    }
                } else if (recents.isNotEmpty()) {
                    Text(
                        text = "Continue Reading",
                        style = G1Type.RowValue,
                        color = G1Colors.TextSecondary,
                        modifier = Modifier.padding(bottom = 10.dp)
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        items(recents, key = { it.video.videoId }) { entry ->
                            val resumeText = listOfNotNull(
                                if (entry.positionMs > 0L) {
                                    "Resume at ${YouTubeParsers.formatTimestamp(entry.positionMs)}"
                                } else null,
                                if (entry.video.videoId in offlineIds) "Saved offline" else null
                            ).joinToString(" \u00b7 ").ifEmpty { null }
                            YouTubeVideoCard(
                                video = entry.video,
                                resumeLabel = resumeText,
                                onClick = { onSelectVideo(entry.video) },
                                onDelete = { onDeleteRecent(entry.video) }
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Try searching an audiobook, podcast, or lecture above.",
                            style = G1Type.RowValue,
                            color = G1Colors.TextDim
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun YouTubeVideoCard(
    video: YouTubeVideo,
    resumeLabel: String?,
    onClick: () -> Unit,
    onDelete: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
            .g1Pressable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = video.title,
                style = G1Type.RowLabel,
                color = G1Colors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(6.dp))
            val meta = listOfNotNull(
                video.channelName.takeIf { it.isNotBlank() },
                video.durationText.takeIf { it.isNotBlank() },
                video.viewCountText.takeIf { it.isNotBlank() }
            ).joinToString(" · ")
            Text(
                text = meta,
                style = G1Type.MetricCaption,
                color = G1Colors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (resumeLabel != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = resumeLabel,
                    style = G1Type.MetricCaption,
                    color = G1Colors.Highlight
                )
            }
        }
        if (onDelete != null) {
            // Same two-tap delete as the Transcribe list: first tap arms (red), second removes the
            // saved captions and the resume entry; disarms after 3 s.
            var armed by remember(video.videoId) { mutableStateOf(false) }
            LaunchedEffect(armed) {
                if (armed) {
                    delay(3_000)
                    armed = false
                }
            }
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .g1Pressable {
                        if (armed) {
                            armed = false
                            onDelete()
                        } else {
                            armed = true
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                G1Icon(
                    name = if (armed) "icon_delete_red" else "icon_delete",
                    modifier = Modifier.size(18.dp),
                    tint = if (armed) G1Colors.Alert else G1Colors.TextDim
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        G1Icon("icon_s_arrow_right", Modifier.size(16.dp), G1Colors.TextSecondary)
    }
}

@Composable
private fun YouTubeReaderPlayerScreen(
    video: YouTubeVideo,
    cues: List<YouTubeCue>,
    activeTrack: YouTubeCaptionTrack?,
    tracksCount: Int,
    loading: Boolean,
    error: String?,
    currentCueIndex: Int,
    isPlaying: Boolean,
    isPaused: Boolean,
    isConnected: Boolean,
    settings: YouTubeReaderSettings,
    onRetry: () -> Unit,
    onPlay: () -> Unit,
    onTogglePause: () -> Unit,
    onStop: () -> Unit,
    onSeekCue: (Int) -> Unit,
    onSkipSeconds: (Int) -> Unit,
    onTogglePocketLock: () -> Unit,
    onOpenSettings: () -> Unit,
    onBack: () -> Unit
) {
    val listState = rememberLazyListState()
    LaunchedEffect(currentCueIndex, cues.size) {
        if (cues.isNotEmpty() && currentCueIndex in cues.indices && !listState.isScrollInProgress) {
            runCatching { listState.animateScrollToItem((currentCueIndex - 1).coerceAtLeast(0)) }
        }
    }

    val currentCue = cues.getOrNull(currentCueIndex)
    val totalMs = cues.lastOrNull()?.let { it.startMs + it.durationMs } ?: 0L
    val currentMs = currentCue?.startMs ?: 0L
    val wrappedLensLines = remember(currentCue?.text, settings.charsPerLine) {
        if (currentCue == null) emptyList()
        else TelepromptLayout.wrapLines(currentCue.text, settings.charsPerLine).take(TelepromptLayout.VISIBLE_LENS_LINES)
    }

    G1Theme {
        G1Scaffold(
            title = "YouTube",
            onBack = onBack,
            actions = {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .g1Pressable(onClick = onOpenSettings),
                    contentAlignment = Alignment.Center
                ) {
                    G1Icon("icon_filter", Modifier.size(20.dp), G1Colors.TextPrimary)
                }
            }
        ) { modifier ->
            Column(modifier = modifier.fillMaxSize()) {
                Spacer(Modifier.height(4.dp))

                // Main card: video header + 5-line live glasses viewport + clickable transcript
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 14.dp)
                    ) {
                        Text(
                            text = video.title,
                            style = G1Type.RowLabel,
                            color = G1Colors.TextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = video.channelName.ifBlank { "YouTube" },
                                style = G1Type.MetricCaption,
                                color = G1Colors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            val trackTag = activeTrack?.let { t ->
                                val kind = if (t.isAutoGenerated) "Auto" else "CC"
                                "${t.languageCode.uppercase(Locale.US)} · $kind" + if (tracksCount > 1) " ▾" else ""
                            }
                            if (trackTag != null) {
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = trackTag,
                                    style = G1Type.MetricCaption,
                                    color = G1Colors.TextPrimary,
                                    modifier = Modifier
                                        .background(G1Colors.SelectedSegment, RoundedCornerShape(8.dp))
                                        .g1Pressable(onClick = onOpenSettings)
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }

                    when {
                        loading -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    CircularProgressIndicator(
                                        color = G1Colors.TextPrimary,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(28.dp)
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    Text("Loading transcript\u2026", style = G1Type.RowValue, color = G1Colors.TextSecondary)
                                }
                            }
                        }
                        error != null || cues.isEmpty() -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = error ?: "No captions available for this video.",
                                        style = G1Type.RowValue,
                                        color = G1Colors.TextSecondary
                                    )
                                    Spacer(Modifier.height(14.dp))
                                    Box(
                                        modifier = Modifier
                                            .background(G1Colors.SelectedSegment, RoundedCornerShape(10.dp))
                                            .g1Pressable(onClick = onRetry)
                                            .padding(horizontal = 18.dp, vertical = 10.dp)
                                    ) {
                                        Text("Retry", style = G1Type.RowValue, color = G1Colors.TextPrimary)
                                    }
                                }
                            }
                        }
                        else -> {
                            // 5-line darker lens preview band (exact mirror of what's on the glasses)
                            BoxWithConstraints(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(152.dp)
                                    .background(Color.Black.copy(alpha = 0.28f))
                            ) {
                                val extraSide = ((1f - settings.widthFraction) * maxWidth.value * 0.42f)
                                    .coerceAtLeast(0f).dp
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 18.dp + extraSide, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    for (row in 0 until TelepromptLayout.VISIBLE_LENS_LINES) {
                                        Text(
                                            text = wrappedLensLines.getOrNull(row) ?: " ",
                                            style = G1Type.RowValue.copy(lineHeight = 24.sp),
                                            color = G1Colors.TextBright,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }

                            // Scrollable timestamped transcript (tap any line to jump!)
                            LazyColumn(
                                state = listState,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                            ) {
                                itemsIndexed(cues) { idx, cue ->
                                    val active = idx == currentCueIndex
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(
                                                if (active) G1Colors.SelectedSegment else Color.Transparent,
                                                RoundedCornerShape(8.dp)
                                            )
                                            .g1Pressable { onSeekCue(idx) }
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Text(
                                            text = YouTubeParsers.formatTimestamp(cue.startMs),
                                            style = G1Type.MetricCaption,
                                            color = if (active) G1Colors.Highlight else G1Colors.TextDim,
                                            modifier = Modifier.width(54.dp)
                                        )
                                        Text(
                                            text = cue.text,
                                            style = G1Type.RowValue,
                                            color = if (active) G1Colors.TextPrimary else G1Colors.TextSecondary,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Scrubber + skip + speed/pocket-lock status bar
                if (cues.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "-15s",
                            style = G1Type.MetricCaption,
                            color = G1Colors.TextPrimary,
                            modifier = Modifier
                                .background(G1Colors.Surface, RoundedCornerShape(8.dp))
                                .g1Pressable { onSkipSeconds(-15) }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                        G1ThinSlider(
                            value = currentCueIndex.toFloat(),
                            onValueChange = { onSeekCue(it.roundToInt()) },
                            valueRange = 0f..cues.lastIndex.coerceAtLeast(1).toFloat(),
                            thumbFillColor = G1Colors.Background,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 10.dp)
                        )
                        Text(
                            text = "+15s",
                            style = G1Type.MetricCaption,
                            color = G1Colors.TextPrimary,
                            modifier = Modifier
                                .background(G1Colors.Surface, RoundedCornerShape(8.dp))
                                .g1Pressable { onSkipSeconds(15) }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${YouTubeParsers.formatTimestamp(currentMs)} / ${YouTubeParsers.formatTimestamp(totalMs)}",
                            style = G1Type.MetricCaption,
                            color = G1Colors.TextSecondary
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = String.format(Locale.US, "%.2gx", settings.speedMultiplier),
                                style = G1Type.MetricCaption,
                                color = G1Colors.TextPrimary,
                                modifier = Modifier.g1Pressable(onClick = onOpenSettings)
                            )
                            Text(
                                text = if (settings.pocketLockEnabled) "Pocket Lock: On" else "Pocket Lock: Off",
                                style = G1Type.MetricCaption,
                                color = if (settings.pocketLockEnabled) G1Colors.Highlight else G1Colors.TextDim,
                                modifier = Modifier.g1Pressable(onClick = onTogglePocketLock)
                            )
                        }
                    }
                } else {
                    Spacer(Modifier.height(12.dp))
                }

                // Bottom action bar (matching Teleprompt)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(G1Dimens.Gutter)
                ) {
                    if (!isPlaying) {
                        YouTubeActionButton(
                            label = "Settings",
                            icon = "icon_filter",
                            modifier = Modifier.weight(1f),
                            onClick = onOpenSettings
                        )
                        YouTubeActionButton(
                            label = if (currentCueIndex > 0) "Resume" else "Play",
                            icon = "icon_play",
                            enabled = cues.isNotEmpty() && !loading,
                            modifier = Modifier.weight(1f),
                            onClick = onPlay
                        )
                    } else {
                        YouTubeActionButton(
                            label = if (isPaused) "Play" else "Pause",
                            icon = if (isPaused) "icon_play" else "icon_pause",
                            modifier = Modifier.weight(1f),
                            onClick = onTogglePause
                        )
                        YouTubeActionButton(
                            label = "End",
                            icon = "icon_close",
                            modifier = Modifier.weight(1f),
                            onClick = onStop
                        )
                    }
                }

                if (!isConnected && cues.isNotEmpty()) {
                    Text(
                        text = "Glasses disconnected — previewing on phone only",
                        style = G1Type.MetricCaption,
                        color = G1Colors.TextDim,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun YouTubeActionButton(
    label: String,
    icon: String,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val contentColor = if (enabled) G1Colors.TextPrimary else G1Colors.TextDim
    Box(
        modifier = modifier
            .height(54.dp)
            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.ButtonRadius))
            .g1Pressable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            G1Icon(name = icon, modifier = Modifier.size(20.dp), tint = contentColor)
            Text(text = label, style = G1Type.RowLabel, color = contentColor)
        }
    }
}

@Composable
private fun YouTubeSettingsSheet(
    settings: YouTubeReaderSettings,
    tracks: List<YouTubeCaptionTrack>,
    activeTrack: YouTubeCaptionTrack?,
    onChange: (YouTubeReaderSettings) -> Unit,
    onSelectTrack: (YouTubeCaptionTrack) -> Unit,
    onDone: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.58f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDone
            ),
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    G1Colors.Surface,
                    RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 18.dp)
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "YouTube Settings",
                    style = G1Type.PageTitle,
                    color = G1Colors.TextPrimary,
                    modifier = Modifier.align(Alignment.Center)
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .size(36.dp)
                        .g1Pressable(onClick = onDone),
                    contentAlignment = Alignment.Center
                ) {
                    G1Icon("icon_close", Modifier.size(18.dp), G1Colors.TextSecondary)
                }
            }

            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Playback Speed", style = G1Type.RowValue, color = G1Colors.TextSecondary)
                Text(
                    String.format(Locale.US, "%.2gx", settings.speedMultiplier),
                    style = G1Type.RowValue,
                    color = G1Colors.TextPrimary
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(G1Colors.SelectedSegment, RoundedCornerShape(10.dp))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                G1Icon("icon_speed_slow", Modifier.size(22.dp), G1Colors.TextPrimary)
                G1ThinSlider(
                    value = settings.speedMultiplier,
                    onValueChange = { raw ->
                        val snapped = (raw * 20f).roundToInt() / 20f
                        onChange(settings.copy(speedMultiplier = snapped.coerceIn(0.5f, 2.5f)))
                    },
                    valueRange = 0.5f..2.5f,
                    thumbFillColor = G1Colors.SelectedSegment,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp)
                )
                G1Icon("icon_speed_quick", Modifier.size(22.dp), G1Colors.TextPrimary)
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { preset ->
                    val sel = kotlin.math.abs(settings.speedMultiplier - preset) < 0.03f
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .background(
                                if (sel) G1Colors.Background else G1Colors.SelectedSegment,
                                RoundedCornerShape(8.dp)
                            )
                            .g1Pressable { onChange(settings.copy(speedMultiplier = preset)) }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "${preset}x",
                            style = G1Type.MetricCaption,
                            color = if (sel) G1Colors.TextBright else G1Colors.TextSecondary
                        )
                    }
                }
            }

            Spacer(Modifier.height(18.dp))
            Text("Lens Width", style = G1Type.RowValue, color = G1Colors.TextSecondary)
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(G1Colors.SelectedSegment, RoundedCornerShape(10.dp))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                G1Icon("icon_teleprompt_width", Modifier.size(22.dp), G1Colors.TextPrimary)
                G1ThinSlider(
                    value = settings.widthFraction,
                    onValueChange = { f ->
                        onChange(
                            settings.copy(
                                widthFraction = f,
                                charsPerLine = TelepromptLayout.widthFractionToChars(f)
                            )
                        )
                    },
                    valueRange = TelepromptLayout.MIN_WIDTH_FRACTION..1.0f,
                    thumbFillColor = G1Colors.SelectedSegment,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp)
                )
            }

            Spacer(Modifier.height(18.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .g1Pressable { onChange(settings.copy(pocketLockEnabled = !settings.pocketLockEnabled)) }
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Keep Playing When Locked", style = G1Type.RowLabel, color = G1Colors.TextPrimary)
                    Text(
                        "Stream captions to G1 while your phone is locked in your pocket",
                        style = G1Type.MetricCaption,
                        color = G1Colors.TextSecondary
                    )
                }
                Spacer(Modifier.width(12.dp))
                Box(
                    modifier = Modifier
                        .width(46.dp)
                        .height(26.dp)
                        .background(
                            if (settings.pocketLockEnabled) G1Colors.SelectedSegment else G1Colors.Divider,
                            RoundedCornerShape(13.dp)
                        )
                        .padding(3.dp),
                    contentAlignment = if (settings.pocketLockEnabled) Alignment.CenterEnd else Alignment.CenterStart
                ) {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .background(
                                if (settings.pocketLockEnabled) G1Colors.Highlight else G1Colors.TextSecondary,
                                CircleShape
                            )
                    )
                }
            }

            if (tracks.size > 1) {
                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = G1Colors.Divider)
                Spacer(Modifier.height(12.dp))
                Text("Caption Track", style = G1Type.RowValue, color = G1Colors.TextSecondary)
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(tracks) { track ->
                        val selected = track.baseUrl == activeTrack?.baseUrl
                        Box(
                            modifier = Modifier
                                .background(
                                    if (selected) G1Colors.Background else G1Colors.SelectedSegment,
                                    RoundedCornerShape(8.dp)
                                )
                                .g1Pressable { onSelectTrack(track) }
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            val label = "${track.name}${if (track.isAutoGenerated) " (Auto)" else ""}"
                            Text(
                                text = label,
                                style = G1Type.MetricCaption,
                                color = if (selected) G1Colors.Highlight else G1Colors.TextPrimary
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(18.dp))
            G1PrimaryAction(label = "Confirm", onClick = onDone)
        }
    }
}
