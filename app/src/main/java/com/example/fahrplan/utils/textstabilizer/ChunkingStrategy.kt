package com.example.fahrplan.utils.textstabilizer

interface ChunkingStrategy {
    /**
     * Evaluates the incoming text.
     * Returns a [ChunkResult] if a complete phrase/sentence is ready.
     * Returns null if we should keep buffering.
     */
    fun evaluate(text: String): ChunkResult?
}
