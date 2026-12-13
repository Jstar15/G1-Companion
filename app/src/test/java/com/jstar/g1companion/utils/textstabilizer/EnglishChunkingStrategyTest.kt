package com.jstar.g1companion.utils.textstabilizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EnglishChunkingStrategyTest {

    private val strategy = EnglishChunkingStrategy(maxChunkLength = 60)

    @Test
    fun testHardPunctuationSplitting() {
        val result = strategy.evaluate("Hello world. How are you?")
        assertNotNull(result)
        assertEquals("Hello world.", result?.toCommit)
        assertEquals("How are you?", result?.remainder)
    }

    @Test
    fun testAbbreviationProtection() {
        val result = strategy.evaluate("Dr. Smith went to the hospital.")
        assertNotNull(result)
        assertEquals("Dr. Smith went to the hospital.", result?.toCommit)
        assertEquals("", result?.remainder)
    }

    @Test
    fun testConnectiveWordSplitting() {
        val text = "I walked all the way home from work and I started cooking dinner"
        val result = strategy.evaluate(text)
        assertNotNull(result)
        assertEquals("I walked all the way home from work", result?.toCommit)
        assertEquals("and I started cooking dinner", result?.remainder)
    }

    @Test
    fun testShortPhraseWithConnectiveDoesNotSplit() {
        val result = strategy.evaluate("cats and dogs")
        assertNull(result)
    }

    @Test
    fun testSubordinatingConjunctionSplitting() {
        val text = "We stayed inside because it was raining outside"
        val result = strategy.evaluate(text)
        assertNotNull(result)
        assertEquals("We stayed inside", result?.toCommit)
        assertEquals("because it was raining outside", result?.remainder)
    }

    @Test
    fun testSoftPunctuationSplitting() {
        val text = "Hello everyone, welcome to the demonstration"
        val result = strategy.evaluate(text)
        assertNotNull(result)
        assertEquals("Hello everyone,", result?.toCommit)
        assertEquals("welcome to the demonstration", result?.remainder)
    }

    @Test
    fun testNumberPreservation() {
        val text = "The item costs 1,000 dollars and pi is 3.14."
        val result = strategy.evaluate(text)
        assertNotNull(result)
        assertEquals("The item costs 1,000 dollars", result?.toCommit)
        assertEquals("and pi is 3.14.", result?.remainder)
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
    fun testTimeoutFallbackWhenTextDoesNotUpdate() {
        val testStrategy = EnglishChunkingStrategy(maxChunkLength = 60, timeoutMs = 1000L)

        val result1 = testStrategy.evaluate("Hello how are you", currentTimeMs = 1000L)
        assertNull(result1)

        val result2 = testStrategy.evaluate("Hello how are you", currentTimeMs = 1500L)
        assertNull(result2)

        val result3 = testStrategy.evaluate("Hello how are you", currentTimeMs = 2000L)
        assertNotNull(result3)
        assertEquals("Hello how are you", result3?.toCommit)
        assertEquals("", result3?.remainder)
    }

    @Test
    fun testChunkingStrategyFactoryReturnsEnglishStrategy() {
        val enStrategy = ChunkingStrategyFactory.getStrategy("en-US")
        assertTrue(enStrategy is EnglishChunkingStrategy)
    }
}
