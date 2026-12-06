package com.example.fahrplan.audio

import kotlin.math.sqrt

/**
 * Pure-Kotlin session speaker-change tracker using cosine similarity over L2-normalized embeddings.
 * Maintains a small in-memory LRU ring of recent speaker centroids (up to [maxSpeakers]) so long
 * multi-speaker sessions stay stable without enrollment or profile drift. 100% JVM unit-testable.
 */
class SpeakerChangeTracker(
    private val maxSpeakers: Int = 4,
    private val sameSpeakerThreshold: Float = 0.42f,
    private val strongChangeThreshold: Float = 0.18f,
    private val returningSpeakerThreshold: Float = 0.46f,
    private val emaAlpha: Float = 0.15f,
    private val minSwitchCooldownMs: Long = 2500L
) {
    data class Decision(
        val speakerChanged: Boolean,
        val activeSpeakerSlot: Int,
        val similarityToActive: Float
    )

    private data class SpeakerSlot(
        val id: Int,
        var centroid: FloatArray,
        var lastSeenMs: Long
    )

    private val slots = mutableListOf<SpeakerSlot>()
    private var activeSlotIndex: Int = -1
    private var nextSpeakerId: Int = 1
    private var pendingCandidate: FloatArray? = null
    private var lastSwitchMs: Long = 0L

    fun reset() {
        slots.clear()
        activeSlotIndex = -1
        nextSpeakerId = 1
        pendingCandidate = null
        lastSwitchMs = 0L
    }

    fun evaluate(rawEmbedding: FloatArray, nowMs: Long = System.currentTimeMillis()): Decision {
        val normEmb = l2Normalize(rawEmbedding)
        if (slots.isEmpty() || activeSlotIndex !in slots.indices) {
            slots.add(SpeakerSlot(id = nextSpeakerId++, centroid = normEmb, lastSeenMs = nowMs))
            activeSlotIndex = 0
            pendingCandidate = null
            return Decision(speakerChanged = false, activeSpeakerSlot = slots[0].id, similarityToActive = 1.0f)
        }

        val active = slots[activeSlotIndex]
        val simToActive = cosineSimilarity(active.centroid, normEmb)

        // 1. Clearly same speaker -> gently update active centroid & clear any pending switch
        if (simToActive >= sameSpeakerThreshold) {
            active.centroid = l2Normalize(emaBlend(active.centroid, normEmb, emaAlpha))
            active.lastSeenMs = nowMs
            pendingCandidate = null
            return Decision(speakerChanged = false, activeSpeakerSlot = active.id, similarityToActive = simToActive)
        }

        val inCooldown = lastSwitchMs > 0L && (nowMs - lastSwitchMs < minSwitchCooldownMs)
        if (inCooldown) {
            return Decision(speakerChanged = false, activeSpeakerSlot = active.id, similarityToActive = simToActive)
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
            pendingCandidate = null
            lastSwitchMs = nowMs
            return Decision(speakerChanged = true, activeSpeakerSlot = target.id, similarityToActive = simToActive)
        }

        // 3. New speaker: trigger immediately on unmistakable shift (<0.18), or confirm on 2nd consecutive low-sim window
        val prevCandidate = pendingCandidate
        val confirmedBySecondWindow = prevCandidate != null && cosineSimilarity(prevCandidate, normEmb) >= 0.40f
        if (simToActive < strongChangeThreshold || confirmedBySecondWindow) {
            val newCentroid = if (confirmedBySecondWindow && prevCandidate != null) {
                l2Normalize(emaBlend(prevCandidate, normEmb, 0.5f))
            } else normEmb

            if (slots.size >= maxSpeakers) {
                // Evict oldest inactive speaker slot
                val evictIdx = slots.indices
                    .filter { it != activeSlotIndex }
                    .minByOrNull { slots[it].lastSeenMs } ?: 0
                slots[evictIdx] = SpeakerSlot(id = nextSpeakerId++, centroid = newCentroid, lastSeenMs = nowMs)
                activeSlotIndex = evictIdx
            } else {
                slots.add(SpeakerSlot(id = nextSpeakerId++, centroid = newCentroid, lastSeenMs = nowMs))
                activeSlotIndex = slots.lastIndex
            }
            pendingCandidate = null
            lastSwitchMs = nowMs
            return Decision(
                speakerChanged = true,
                activeSpeakerSlot = slots[activeSlotIndex].id,
                similarityToActive = simToActive
            )
        }

        // Borderline single window: hold as candidate to confirm on next voiced frame
        pendingCandidate = normEmb
        return Decision(speakerChanged = false, activeSpeakerSlot = active.id, similarityToActive = simToActive)
    }

    companion object {
        fun l2Normalize(vec: FloatArray): FloatArray {
            var sumSq = 0.0
            for (v in vec) sumSq += v.toDouble() * v.toDouble()
            val norm = sqrt(sumSq).toFloat()
            if (norm <= 1e-8f) return vec.copyOf()
            return FloatArray(vec.size) { i -> vec[i] / norm }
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
