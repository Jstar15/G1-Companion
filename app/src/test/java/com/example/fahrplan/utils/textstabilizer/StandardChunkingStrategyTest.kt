package com.example.fahrplan.utils.textstabilizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StandardChunkingStrategyTest {

    private val strategy = StandardChunkingStrategy(maxChunkLength = 60)

    @Test
    fun testHardPunctuationSplitting() {
        val result = strategy.evaluate("Hello world. How are you?")
        assertNotNull(result)
        assertEquals("Hello world.", result?.toCommit)
        assertEquals("How are you?", result?.remainder)
    }

    @Test
    fun testQuestionMarkSplitting() {
        val result = strategy.evaluate("How are you? I am fine.")
        assertNotNull(result)
        assertEquals("How are you?", result?.toCommit)
        assertEquals("I am fine.", result?.remainder)
    }

    @Test
    fun testExclamationMarkSplitting() {
        val result = strategy.evaluate("Welcome to live translation! It works great.")
        assertNotNull(result)
        assertEquals("Welcome to live translation!", result?.toCommit)
        assertEquals("It works great.", result?.remainder)
    }

    @Test
    fun testCommaSoftPunctuationSplitting() {
        val result = strategy.evaluate("Hello everyone, welcome to the live demonstration")
        assertNotNull(result)
        assertEquals("Hello everyone,", result?.toCommit)
        assertEquals("welcome to the live demonstration", result?.remainder)
    }

    @Test
    fun testSemicolonSoftPunctuationSplitting() {
        val result = strategy.evaluate("This is line one; this is line two")
        assertNotNull(result)
        assertEquals("This is line one;", result?.toCommit)
        assertEquals("this is line two", result?.remainder)
    }

    @Test
    fun testNumberPreservation() {
        // "1,000" contains a comma surrounded by numbers -> should not split at "1,"
        // "3.14" contains a period surrounded by numbers -> should not split at "3."
        val text = "The item costs 1,000 dollars and pi is 3.14"
        val result = strategy.evaluate(text)
        // Length of text is 43 (< 60), no hard/soft boundary outside numbers -> returns null
        assertNull(result)
    }

    @Test
    fun testMaxLengthFallbackWordBoundarySplitting() {
        val text = "Hello world how are you doing today I hope everything is going well for you"
        assertTrue(text.length >= 60)
        val result = strategy.evaluate(text)
        assertNotNull(result)
        assertTrue(result!!.toCommit.length < 60)
        assertEquals("Hello world how are you doing today I hope everything is", result.toCommit)
        assertEquals("going well for you", result.remainder)
    }

    @Test
    fun testShortTextWithoutPunctuationReturnsNull() {
        val result = strategy.evaluate("Hello how are you")
        assertNull(result)
    }

    @Test
    fun testChunkingStrategyFactoryBaseCode() {
        val enStrategy = ChunkingStrategyFactory.getStrategy("en-US")
        assertTrue(enStrategy is StandardChunkingStrategy)

        val thStrategy = ChunkingStrategyFactory.getStrategy("th-TH")
        assertTrue(thStrategy is ThaiChunkingStrategy)
    }
}
