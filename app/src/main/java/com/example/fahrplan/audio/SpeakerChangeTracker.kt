package com.example.fahrplan.audio

import kotlin.math.sqrt

/**
 * Pure-Kotlin session speaker-change tracker using cosine similarity over L2-normalized embeddings.
 * Maintains a small in-memory LRU ring of recent speaker centroids (up to [maxSpeakers]) so long
 * multi-speaker sessions stay stable without enrollment or profile drift. 100% JVM unit-testable.
 */
class SpeakerChangeTracker(
    private val maxSpeakers: Int = 8,
    private val sameSpeakerThreshold: Float = 0.45f,
    private val strongChangeThreshold: Float = 0.25f,
    private val returningSpeakerThreshold: Float = 0.48f,
    private val emaAlpha: Float = 0.15f,
    private val minSwitchCooldownMs: Long = 1500L
) {
    data class Decision(
        val speakerChanged: Boolean,
        val activeSpeakerSlot: Int,
        val similarityToActive: Float,
        val speakerLabel: String = "S$activeSpeakerSlot"
    )

    private data class SpeakerSlot(
        val id: Int,
        var label: String,
        var centroid: FloatArray,
        var lastSeenMs: Long
    )

    private val slots = mutableListOf<SpeakerSlot>()
    private var activeSlotIndex: Int = -1
    private var nextSpeakerId: Int = 1
    private var nextMaleNum: Int = 1
    private var nextFemaleNum: Int = 1
    private var nextNeutralNum: Int = 1
    private var pendingCandidate: FloatArray? = null
    private var lastSwitchMs: Long = 0L

    fun reset() {
        slots.clear()
        activeSlotIndex = -1
        nextSpeakerId = 1
        nextMaleNum = 1
        nextFemaleNum = 1
        nextNeutralNum = 1
        pendingCandidate = null
        lastSwitchMs = 0L
    }

    private fun allocateLabel(pitchHz: Float): String = when {
        pitchHz in 70f..155f -> "M${nextMaleNum++}"
        pitchHz in 175f..340f -> "W${nextFemaleNum++}"
        else -> "S${nextNeutralNum++}"
    }

    private fun maybeRefineNeutralLabel(slot: SpeakerSlot, pitchHz: Float) {
        if (!slot.label.startsWith("S")) return
        when {
            pitchHz in 70f..155f -> slot.label = "M${nextMaleNum++}"
            pitchHz in 175f..340f -> slot.label = "W${nextFemaleNum++}"
        }
    }

    fun evaluate(
        rawEmbedding: FloatArray,
        nowMs: Long = System.currentTimeMillis(),
        pitchHz: Float = 0f
    ): Decision {
        val normEmb = l2Normalize(rawEmbedding)
        if (slots.isEmpty() || activeSlotIndex !in slots.indices) {
            val label = allocateLabel(pitchHz)
            slots.add(SpeakerSlot(id = nextSpeakerId++, label = label, centroid = normEmb, lastSeenMs = nowMs))
            activeSlotIndex = 0
            pendingCandidate = null
            return Decision(
                speakerChanged = false,
                activeSpeakerSlot = slots[0].id,
                similarityToActive = 1.0f,
                speakerLabel = label
            )
        }

        val active = slots[activeSlotIndex]
        val simToActive = cosineSimilarity(active.centroid, normEmb)

        // 1. Clearly same speaker -> gently update active centroid & clear any pending switch
        if (simToActive >= sameSpeakerThreshold) {
            active.centroid = l2Normalize(emaBlend(active.centroid, normEmb, emaAlpha))
            active.lastSeenMs = nowMs
            maybeRefineNeutralLabel(active, pitchHz)
            pendingCandidate = null
            return Decision(
                speakerChanged = false,
                activeSpeakerSlot = active.id,
                similarityToActive = simToActive,
                speakerLabel = active.label
            )
        }

        val inCooldown = lastSwitchMs > 0L && (nowMs - lastSwitchMs < minSwitchCooldownMs)
        if (inCooldown) {
            return Decision(
                speakerChanged = false,
                activeSpeakerSlot = active.id,
                similarityToActive = simToActive,
                speakerLabel = active.label
            )
        }

        // 2. Check if this matches a different returning speaker already in the session ring
        var bestOtherIdx = -1
        var bestOtherSim = -1f
        for (i in slots.indices) {
            if (i == activeSlotIndex) continue
            val s = cosineSimilarity(slots[i].centroid, normEmb)
            if (s > bestOtherSim) {
                bestOtherSim = s
                bestOtherIdx = i
            }
        }
        if (bestOtherIdx >= 0 && bestOtherSim >= returningSpeakerThreshold && bestOtherSim > simToActive + 0.08f) {
            activeSlotIndex = bestOtherIdx
            val target = slots[activeSlotIndex]
            target.centroid = l2Normalize(emaBlend(target.centroid, normEmb, emaAlpha))
            target.lastSeenMs = nowMs
            maybeRefineNeutralLabel(target, pitchHz)
            pendingCandidate = null
            lastSwitchMs = nowMs
            return Decision(
                speakerChanged = true,
                activeSpeakerSlot = target.id,
                similarityToActive = simToActive,
                speakerLabel = target.label
            )
        }

        // 3. New speaker: trigger immediately on unmistakable shift (<0.25), or confirm on 2nd consecutive low-sim window
        val prevCandidate = pendingCandidate
        val confirmedBySecondWindow = prevCandidate != null && cosineSimilarity(prevCandidate, normEmb) >= 0.40f
        if (simToActive < strongChangeThreshold || confirmedBySecondWindow) {
            val newCentroid = if (confirmedBySecondWindow && prevCandidate != null) {
                l2Normalize(emaBlend(prevCandidate, normEmb, 0.5f))
            } else normEmb
            val newLabel = allocateLabel(pitchHz)

            if (slots.size >= maxSpeakers) {
                // Evict oldest inactive speaker slot
                val evictIdx = slots.indices
                    .filter { it != activeSlotIndex }
                    .minByOrNull { slots[it].lastSeenMs } ?: 0
                slots[evictIdx] = SpeakerSlot(id = nextSpeakerId++, label = newLabel, centroid = newCentroid, lastSeenMs = nowMs)
                activeSlotIndex = evictIdx
            } else {
                slots.add(SpeakerSlot(id = nextSpeakerId++, label = newLabel, centroid = newCentroid, lastSeenMs = nowMs))
                activeSlotIndex = slots.lastIndex
            }
            pendingCandidate = null
            lastSwitchMs = nowMs
            return Decision(
                speakerChanged = true,
                activeSpeakerSlot = slots[activeSlotIndex].id,
                similarityToActive = simToActive,
                speakerLabel = newLabel
            )
        }

        // Borderline single window: hold as candidate to confirm on next voiced frame
        pendingCandidate = normEmb
        return Decision(
            speakerChanged = false,
            activeSpeakerSlot = active.id,
            similarityToActive = simToActive,
            speakerLabel = active.label
        )
    }

    companion object {
        fun l2Normalize(vec: FloatArray): FloatArray {
            var sumSq = 0.0
            for (v in vec) sumSq += v.toDouble() * v.toDouble()
            val norm = sqrt(sumSq).toFloat()
            if (norm <= 1e-8f) return vec.copyOf()
            return FloatArray(vec.size) { i -> vec[i] / norm }
        }

        /**
         * Fast (<0.5 ms) median fundamental frequency (F0) estimator on 16 kHz normalized speech
         * via normalized autocorrelation across 75..320 Hz. Returns 0f if unvoiced/ambiguous.
         */
        fun estimateMedianPitchHz(samples16k: FloatArray, sampleRate: Int = 16_000): Float {
            val frameLen = 480 // 30 ms
            val step = 1_600   // sample every 100 ms across the 1.2s window (~10 frames)
            val minLag = sampleRate / 320 // 50 samples (320 Hz)
            val maxLag = sampleRate / 75  // 213 samples (75 Hz)
            if (samples16k.size < frameLen + maxLag) return 0f

            val pitches = FloatArray(16)
            var count = 0
            var offset = 0
            while (offset + frameLen + maxLag <= samples16k.size && count < pitches.size) {
                var energy = 0.0
                for (i in 0 until frameLen) {
                    val v = samples16k[offset + i].toDouble()
                    energy += v * v
                }
                if (energy > 0.005 * frameLen) {
                    var bestLag = -1
                    var bestCorr = 0.45 // require strong harmonic periodicity
                    var foundStrongPeak = false
                    var lag = minLag
                    while (lag <= maxLag) {
                        var num = 0.0
                        var denB = 0.0
                        var i = 0
                        while (i < frameLen) {
                            val a = samples16k[offset + i].toDouble()
                            val b = samples16k[offset + i + lag].toDouble()
                            num += a * b
                            denB += b * b
                            i += 2 // 2x decimated inner loop -> <0.3 ms total
                        }
                        val denom = sqrt((energy * 0.5) * denB)
                        val corr = if (denom > 1e-8) num / denom else 0.0
                        if (corr > bestCorr) {
                            bestCorr = corr
                            bestLag = lag
                            if (corr >= 0.75) foundStrongPeak = true
                        } else if (foundStrongPeak && corr < bestCorr - 0.08) {
                            // Stop at the first strong harmonic peak so 2x-lag sub-harmonics never halve female F0
                            break
                        }
                        lag += 1
                    }
                    if (bestLag > 0) {
                        pitches[count++] = sampleRate.toFloat() / bestLag.toFloat()
                    }
                }
                offset += step
            }
            if (count < 2) return 0f
            pitches.sort(0, count)
            return pitches[count / 2]
        }

        fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
            if (a.size != b.size || a.isEmpty()) return 0f
            var dot = 0.0
            for (i in a.indices) dot += a[i].toDouble() * b[i].toDouble()
            return dot.toFloat().coerceIn(-1f, 1f)
        }

        private fun emaBlend(current: FloatArray, incoming: FloatArray, alpha: Float): FloatArray {
            val oneMinus = 1f - alpha
            return FloatArray(current.size) { i -> oneMinus * current[i] + alpha * incoming[i] }
        }
    }
}
