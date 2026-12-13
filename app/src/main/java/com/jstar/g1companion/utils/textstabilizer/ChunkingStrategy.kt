package com.jstar.g1companion.utils.textstabilizer

interface ChunkingStrategy {
    /**
     * Evaluates the incoming text.
     * Returns a [ChunkResult] if a complete phrase/sentence is ready or timeout reached.
     * Returns null if we should keep buffering.
     *
     * @param text The current uncommitted text.
     * @param currentTimeMs Timestamp in milliseconds, defaults to System.currentTimeMillis().
     */
    fun evaluate(text: String, currentTimeMs: Long = System.currentTimeMillis()): ChunkResult?

    /**
     * Resets internal state or timing held by the strategy.
     */
    fun reset()
}
