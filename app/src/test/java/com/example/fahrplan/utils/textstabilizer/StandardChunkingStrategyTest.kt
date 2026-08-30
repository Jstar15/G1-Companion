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
    fun testCommaClauseSplitting() {
        val result = strategy.evaluate("Hello everyone, welcome to the live demonstration")
        assertNotNull(result)
        assertEquals("Hello everyone,", result?.toCommit)
        assertEquals("welcome to the live demonstration", result?.remainder)
    }

    @Test
    fun testSemicolonClauseSplitting() {
        val result = strategy.evaluate("This is line one; this is line two")
        assertNotNull(result)
        assertEquals("This is line one;", result?.toCommit)
        assertEquals("this is line two", result?.remainder)
    }

    @Test
    fun testNumberPreservation() {
        val text = "The item costs 1,000 dollars and pi is 3.14."
        val result = strategy.evaluate(text)
        assertNotNull(result)
        assertEquals("The item costs 1,000 dollars and pi is 3.14.", result?.toCommit)
        assertEquals("", result?.remainder)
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
    fun testThaiChunkingStrategySpaceSplitting() {
        val thStrategy = ThaiChunkingStrategy()
        val text = "สวัสดีครับ วันนี้"
        val result = thStrategy.evaluate(text)
        assertNotNull(result)
        assertEquals("สวัสดีครับ", result?.toCommit)
        assertEquals("วันนี้", result?.remainder)
    }

    @Test
    fun testChunkingStrategyFactoryBaseCode() {
        val enStrategy = ChunkingStrategyFactory.getStrategy("en-US")
        assertTrue(enStrategy is StandardChunkingStrategy)

        val thStrategy = ChunkingStrategyFactory.getStrategy("th-TH")
        assertTrue(thStrategy is ThaiChunkingStrategy)
    }

    @Test
    fun testTimeoutFallbackWhenTextDoesNotUpdateForOneSecond() {
        val testStrategy = StandardChunkingStrategy(maxChunkLength = 60, timeoutMs = 1000L)

        // Initial call at t = 1000ms
        val result1 = testStrategy.evaluate("Hello how are you", currentTimeMs = 1000L)
        assertNull(result1)

        // Call 500ms later with same text (t = 1500ms) -> should still return null
        val result2 = testStrategy.evaluate("Hello how are you", currentTimeMs = 1500L)
        assertNull(result2)

        // Call 1000ms after initial call with same text (t = 2000ms) -> timeout reached!
        val result3 = testStrategy.evaluate("Hello how are you", currentTimeMs = 2000L)
        assertNotNull(result3)
        assertEquals("Hello how are you", result3?.toCommit)
        assertEquals("", result3?.remainder)
    }

    @Test
    fun testCjkPunctuationSplitting() {
        val result = strategy.evaluate("こんにちは。元気ですか？")
        assertNotNull(result)
        assertEquals("こんにちは。", result?.toCommit)
        assertEquals("元気ですか？", result?.remainder)
    }

    @Test
    fun testThaiTimeoutFallbackWhenTextDoesNotUpdateForOneSecond() {
        val thStrategy = ThaiChunkingStrategy(timeoutMs = 1000L)

        // Initial call at t = 1000ms
        val result1 = thStrategy.evaluate("สวัสดีครับ", currentTimeMs = 1000L)
        assertNull(result1)

        // Call at t = 2000ms with same text -> timeout reached!
        val result2 = thStrategy.evaluate("สวัสดีครับ", currentTimeMs = 2000L)
        assertNotNull(result2)
        assertEquals("สวัสดีครับ", result2?.toCommit)
        assertEquals("", result2?.remainder)
    }
}
