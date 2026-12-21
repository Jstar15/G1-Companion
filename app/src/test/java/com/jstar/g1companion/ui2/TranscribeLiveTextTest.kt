package com.jstar.g1companion.ui2.screens

import org.junit.Assert.assertEquals
import org.junit.Test

class TranscribeLiveTextTest {

    @Test
    fun `includes live partial text when no phrase is finalized yet`() {
        assertEquals(
            "Testing native transcribe",
            mergeLiveTranscript(emptyList(), "  Testing native transcribe  ")
        )
    }

    @Test
    fun `appends live partial after finalized phrases`() {
        assertEquals(
            "First sentence.\nSecond sentence in progress",
            mergeLiveTranscript(
                lines = listOf("First sentence.", " "),
                partialTranscript = "Second sentence in progress"
            )
        )
    }

    @Test
    fun `does not duplicate partial if it matches the last finalized line`() {
        assertEquals(
            "Already committed",
            mergeLiveTranscript(
                lines = listOf("Already committed"),
                partialTranscript = "Already committed"
            )
        )
    }
}
