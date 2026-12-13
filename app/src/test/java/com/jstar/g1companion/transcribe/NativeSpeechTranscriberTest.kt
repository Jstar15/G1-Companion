package com.jstar.g1companion.transcribe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeSpeechTranscriberTest {

    @Test
    fun `commits previous English sentence when new partial starts with common word like and or there`() {
        val prev = "you'll see your time will come and I thought about that every single day"
        assertTrue(NativeSpeechTranscriber.shouldCommitPreviousPartial(prev, "and"))
        assertTrue(NativeSpeechTranscriber.shouldCommitPreviousPartial(prev, "and now I really"))

        val cafePrev = "At the front there's a big display cabinet full of treats"
        assertTrue(NativeSpeechTranscriber.shouldCommitPreviousPartial(cafePrev, "there"))
        assertTrue(NativeSpeechTranscriber.shouldCommitPreviousPartial(cafePrev, "there are small slices"))

        val sameStarterPrev = "and then this happened this responsibility and I didn't want it"
        assertTrue(NativeSpeechTranscriber.shouldCommitPreviousPartial(sameStarterPrev, "and"))
        assertTrue(NativeSpeechTranscriber.shouldCommitPreviousPartial(sameStarterPrev, "and now I"))
    }

    @Test
    fun `does not commit when partial grows or revises opening filler word`() {
        assertFalse(
            NativeSpeechTranscriber.shouldCommitPreviousPartial(
                "what you're saying",
                "what you're saying to them"
            )
        )
        assertFalse(
            NativeSpeechTranscriber.shouldCommitPreviousPartial(
                "uh hello everyone today",
                "hello everyone today we are"
            )
        )
    }

    @Test
    fun `commits previous Thai phrase on utterance jump and preserves growing Thai phrase`() {
        assertTrue(
            NativeSpeechTranscriber.shouldCommitPreviousPartial(
                "สวัสดีครับวันนี้",
                "ขอบคุณมาก"
            )
        )
        assertFalse(
            NativeSpeechTranscriber.shouldCommitPreviousPartial(
                "สวัสดีครับ",
                "สวัสดีครับวันนี้"
            )
        )
    }

    @Test
    fun `stripCommittedPrefix handles exact match and mid-prefix word revision`() {
        assertEquals(
            "and I bought coffee",
            NativeSpeechTranscriber.stripCommittedPrefix(
                "I went to the store and I bought coffee",
                "I went to the store"
            )
        )
        assertEquals(
            "and I bought coffee",
            NativeSpeechTranscriber.stripCommittedPrefix(
                "I went to the store and I bought coffee",
                "I went to a store"
            )
        )
    }
}
