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
    fun testCommasDoNotCausePrematureSplitting() {
        // Commas should NOT split mid-sentence
        val result = strategy.evaluate("Hello everyone, welcome to the live demonstration")
        assertNull(result)
    }

    @Test
    fun testSemicolonsDoNotCausePrematureSplitting() {
        // Semicolons should NOT split mid-sentence unless reaching max chunk length
        val result = strategy.evaluate("This is line one; this is line two")
        assertNull(result)
    }

    @Test
    fun testNumberPreservation() {
        val text = "The item costs 1,000 dollars and pi is 3.14"
        val result = strategy.evaluate(text)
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
}
