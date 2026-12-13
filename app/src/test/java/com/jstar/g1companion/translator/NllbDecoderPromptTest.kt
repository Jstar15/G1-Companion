package com.jstar.g1companion.translator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round 2 / R2.4: NLLB's decoder prompt must be `[decoder_start_token_id = </s> = 2, tgt_lang_id, ...]`.
 * Feeding the language id as the first token skipped the start token and shifted every position.
 */
class NllbDecoderPromptTest {

    private val nllb = NllbMode.NLLB_CACHE
    private val madlad = NllbMode.MADLAD_CACHE
    private val languageId = 256_047 // some NLLB language slot

    @Test
    fun `step one feeds the decoder start token for nllb`() {
        assertEquals(
            NllbDecoderPrompt.DECODER_START_TOKEN,
            NllbDecoderPrompt.inputToken(1, nllb, languageId, previousToken = 999)
        )
        assertEquals(2, NllbDecoderPrompt.DECODER_START_TOKEN)
    }

    @Test
    fun `step two feeds the target language id`() {
        assertEquals(
            languageId,
            NllbDecoderPrompt.inputToken(2, nllb, languageId, previousToken = 12345)
        )
    }

    @Test
    fun `step three feeds the previously generated token`() {
        assertEquals(
            12345,
            NllbDecoderPrompt.inputToken(3, nllb, languageId, previousToken = 12345)
        )
        assertEquals(
            77,
            NllbDecoderPrompt.inputToken(4, nllb, languageId, previousToken = 77)
        )
    }

    @Test
    fun `step one prediction is discarded for nllb but kept for madlad`() {
        assertTrue(NllbDecoderPrompt.isBootstrapStep(1, nllb, languageId))
        assertFalse("the bootstrap token must not enter the output", NllbDecoderPrompt.recordsOutput(1, nllb, languageId))
        assertTrue("step two is the first real output token", NllbDecoderPrompt.recordsOutput(2, nllb, languageId))

        assertFalse(NllbDecoderPrompt.isBootstrapStep(1, madlad, languageId))
        assertTrue(NllbDecoderPrompt.recordsOutput(1, madlad, languageId))
    }

    @Test
    fun `an unknown language id falls back to the start token only`() {
        assertFalse(NllbDecoderPrompt.usesLanguagePrompt(nllb, languageId = -1))
        assertFalse(NllbDecoderPrompt.isBootstrapStep(1, nllb, languageId = -1))
        assertTrue(NllbDecoderPrompt.recordsOutput(1, nllb, languageId = -1))
        // Without a language token step 2 must not inject the invalid id.
        assertEquals(
            NllbDecoderPrompt.DECODER_START_TOKEN,
            NllbDecoderPrompt.inputToken(1, nllb, languageId = -1, previousToken = 5)
        )
        assertEquals(
            5,
            NllbDecoderPrompt.inputToken(2, nllb, languageId = -1, previousToken = 5)
        )
    }

    @Test
    fun `prompt sequence is bos language then generated tokens`() {
        val previous = 4242
        val steps = (1..4).map { step ->
            NllbDecoderPrompt.inputToken(step, nllb, languageId, previousToken = previous)
        }
        assertEquals(listOf(2, languageId, previous, previous), steps)
        assertEquals(
            "only the bootstrap step is dropped",
            listOf(false, true, true, true),
            (1..4).map { NllbDecoderPrompt.recordsOutput(it, nllb, languageId) }
        )
    }

    /**
     * Round 3 / S3.0: the bootstrap prediction may legitimately be `</s>`.
     *
     * The decode loop is `while (max != eos && j < 100)`. When step 1's discarded prediction is the
     * EOS id, that condition ended the loop after a single step and the translation came back empty.
     * Translator therefore resets `max` to -1 for the bootstrap step; this test pins the contract
     * that the step is NOT recorded, plus the sentinel that must replace an EOS bootstrap result.
     */
    @Test
    fun `an eos bootstrap prediction must not end the decode loop`() {
        val eos = 2
        // Step 1 is the bootstrap step for NLLB with a known language id.
        assertFalse(
            "the bootstrap step must not be recorded",
            NllbDecoderPrompt.recordsOutput(1, nllb, languageId)
        )
        // And a bootstrap argmax that happens to be EOS has to be replaced by the "no stop" sentinel.
        val max = if (NllbDecoderPrompt.recordsOutput(1, nllb, languageId)) eos else -1
        assertEquals(-1, max)
        assertTrue("the loop condition must not see EOS", max != eos)

        // The very next step still feeds the language id, so decoding continues with the real prompt.
        assertEquals(languageId, NllbDecoderPrompt.inputToken(2, nllb, languageId, previousToken = max))
    }

    @Test
    fun `a real eos at a recorded step still ends the loop`() {
        val eos = 2
        // Step 2 is a real output step: its EOS must be recorded and must terminate decoding.
        assertTrue(NllbDecoderPrompt.recordsOutput(2, nllb, languageId))
        val max = if (NllbDecoderPrompt.recordsOutput(2, nllb, languageId)) eos else -1
        assertEquals(eos, max)
    }
}
