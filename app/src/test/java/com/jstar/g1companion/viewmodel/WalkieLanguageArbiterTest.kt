package com.jstar.g1companion.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WalkieLanguageArbiterTest {

    @Test
    fun englishSpeechBeatsThaiTransliterationEvenWhenMlKitFavorsThaiScript() {
        val en = WalkieLanguageArbiter.Candidate(
            sideId = 0,
            languageCode = "en",
            text = "How are you doing today",
            mlKitConfidence = 0.92
        )
        // Classic Thai Zipformer hallucination on English audio — ML Kit scores Thai script 0.999!
        val th = WalkieLanguageArbiter.Candidate(
            sideId = 1,
            languageCode = "th",
            text = "เฮา อาร์ ยู ดู อิ้ง ทู เดย์",
            mlKitConfidence = 0.999
        )

        val decision = WalkieLanguageArbiter.pickWinner(listOf(en, th))
        assertNotNull(decision)
        assertEquals(0, decision!!.winner.sideId)
        assertEquals(1, decision.runnerUp?.sideId)
        assertTrue(
            "Expected English (${decision.winnerScore}) > Thai (${decision.runnerUpScore})",
            decision.winnerScore > decision.runnerUpScore
        )
    }

    @Test
    fun englishSpeechBeatsUnspacedThaiTransliteration() {
        val en = WalkieLanguageArbiter.Candidate(
            sideId = 0,
            languageCode = "en",
            text = "Can we go to the beach later",
            mlKitConfidence = 0.91
        )
        val th = WalkieLanguageArbiter.Candidate(
            sideId = 1,
            languageCode = "th",
            text = "แคนวีโกทูเดอะบีชเลเทอร์",
            mlKitConfidence = 0.999
        )

        val decision = WalkieLanguageArbiter.pickWinner(listOf(en, th))
        assertEquals(0, decision!!.winner.sideId)
    }

    @Test
    fun thaiSpeechBeatsEnglishHallucination() {
        val en = WalkieLanguageArbiter.Candidate(
            sideId = 0,
            languageCode = "en",
            text = "so a d cup one knee by in cow",
            mlKitConfidence = 0.94
        )
        val th = WalkieLanguageArbiter.Candidate(
            sideId = 1,
            languageCode = "th",
            text = "สวัสดีครับ วันนี้ไปกินข้าวที่ไหนดี",
            mlKitConfidence = 0.99
        )

        val decision = WalkieLanguageArbiter.pickWinner(listOf(en, th))
        assertEquals(1, decision!!.winner.sideId)
        assertEquals(0, decision.runnerUp?.sideId)
    }

    @Test
    fun shortThaiGreetingBeatsEnglishPhoneticGuess() {
        val en = WalkieLanguageArbiter.Candidate(
            sideId = 0,
            languageCode = "en",
            text = "cop coon crap",
            mlKitConfidence = 0.80
        )
        val th = WalkieLanguageArbiter.Candidate(
            sideId = 1,
            languageCode = "th",
            text = "ขอบคุณครับ",
            mlKitConfidence = 0.99
        )

        val decision = WalkieLanguageArbiter.pickWinner(listOf(en, th))
        assertEquals(1, decision!!.winner.sideId)
    }

    @Test
    fun shortEnglishGreetingBeatsThaiLoanwordTransliteration() {
        val en = WalkieLanguageArbiter.Candidate(
            sideId = 0,
            languageCode = "en",
            text = "Hello thank you",
            mlKitConfidence = 0.90
        )
        val th = WalkieLanguageArbiter.Candidate(
            sideId = 1,
            languageCode = "th",
            text = "ฮัลโหล แทงค์ ยู",
            mlKitConfidence = 0.999
        )

        val decision = WalkieLanguageArbiter.pickWinner(listOf(en, th))
        assertEquals(0, decision!!.winner.sideId)
    }

    @Test
    fun fillerOnlyLosesToRealSpeech() {
        val en = WalkieLanguageArbiter.Candidate(
            sideId = 0,
            languageCode = "en",
            text = "uh um",
            mlKitConfidence = 0.85
        )
        val th = WalkieLanguageArbiter.Candidate(
            sideId = 1,
            languageCode = "th",
            text = "สบายดีไหมครับ",
            mlKitConfidence = 0.99
        )

        val decision = WalkieLanguageArbiter.pickWinner(listOf(en, th))
        assertEquals(1, decision!!.winner.sideId)
    }
}
