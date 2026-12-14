package com.jstar.g1companion.viewmodel

/**
 * Picks the most plausible transcript when two single-language ASR models (e.g. English + Thai
 * Zipformer) both decode the same shared microphone utterance.
 *
 * Raw ML Kit language-ID confidence cannot be compared directly across different scripts: any
 * Thai Unicode string—even phonetic gibberish hallucinated from English speech—scores ~0.999
 * because the Thai script is unique, whereas real English shares Latin script and often scores
 * 0.85–0.96. Instead, this arbiter scores linguistic coherence inside each candidate's own
 * language (known-word coverage, natural bigrams, fragmentation/transliteration penalties, and
 * meaningful length).
 */
internal object WalkieLanguageArbiter {

    data class Candidate(
        val sideId: Int,
        val languageCode: String,
        val text: String,
        val mlKitConfidence: Double
    )

    data class Decision(
        val winner: Candidate,
        val runnerUp: Candidate?,
        val winnerScore: Double,
        val runnerUpScore: Double
    )

    fun pickWinner(candidates: List<Candidate>): Decision? {
        if (candidates.isEmpty()) return null
        if (candidates.size == 1) {
            val only = candidates.first()
            return Decision(only, null, scoreCandidate(only), 0.0)
        }
        val scored = candidates
            .map { it to scoreCandidate(it) }
            .sortedWith(
                compareByDescending<Pair<Candidate, Double>> { it.second }
                    .thenByDescending { meaningfulUnits(it.first.text, it.first.languageCode) }
                    .thenByDescending { it.first.mlKitConfidence }
            )
        val best = scored[0]
        val second = scored.firstOrNull { it.first.sideId != best.first.sideId }
        return Decision(
            winner = best.first,
            runnerUp = second?.first,
            winnerScore = best.second,
            runnerUpScore = second?.second ?: 0.0
        )
    }

    internal fun scoreCandidate(candidate: Candidate): Double {
        val text = candidate.text.trim()
        if (text.isEmpty()) return 0.0
        return when (candidate.languageCode.take(2).lowercase()) {
            "en" -> scoreEnglish(text)
            "th" -> scoreThai(text)
            else -> scoreGeneric(text, candidate.mlKitConfidence)
        }
    }

    private fun scoreEnglish(text: String): Double {
        val rawTokens = text.lowercase()
            .replace(Regex("[^a-z'\\s]"), " ")
            .trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
        if (rawTokens.isEmpty()) return 0.0

        val latinChars = text.count { it in 'a'..'z' || it in 'A'..'Z' }
        val nonSpaceChars = text.count { !it.isWhitespace() }.coerceAtLeast(1)
        val scriptPurity = latinChars.toDouble() / nonSpaceChars
        if (scriptPurity < 0.5) return 0.05

        // Pure filler utterances ("uh", "um", "ah") should lose to real speech.
        if (rawTokens.all { it in ENGLISH_FILLERS }) return 0.05

        var dictHits = 0
        var straySingleLetters = 0
        var noVowelWords = 0
        var repeatedAdjacent = 0
        for (i in rawTokens.indices) {
            val token = rawTokens[i]
            val bare = token.trim('\'')
            if (bare.isEmpty()) continue
            if (bare in ENGLISH_COMMON_WORDS || token in ENGLISH_COMMON_WORDS) {
                dictHits++
            }
            if (bare.length == 1 && bare != "i" && bare != "a") {
                straySingleLetters++
            }
            if (bare.length >= 2 && bare.none { it in "aeiouy" }) {
                noVowelWords++
            }
            if (i > 0 && rawTokens[i] == rawTokens[i - 1]) {
                repeatedAdjacent++
            }
        }

        var bigramHits = 0
        for (i in 0 until rawTokens.size - 1) {
            val pair = "${rawTokens[i]} ${rawTokens[i + 1]}"
            if (pair in ENGLISH_COMMON_BIGRAMS) bigramHits++
        }

        val hitRate = dictHits.toDouble() / rawTokens.size
        val bigramBonus = (bigramHits * 0.14).coerceAtMost(0.30)
        val lengthBonus = when {
            rawTokens.size >= 4 && hitRate >= 0.5 -> 0.12
            rawTokens.size >= 2 && hitRate >= 0.5 -> 0.06
            else -> 0.0
        }
        val fragmentPenalty = (straySingleLetters.toDouble() / rawTokens.size) * 0.35 +
            (noVowelWords.toDouble() / rawTokens.size) * 0.30 +
            (repeatedAdjacent.toDouble() / rawTokens.size) * 0.25

        // Short choppy 1-2 char English fragments ("a d", "so a") are classic Thai-speech hallucinations.
        val avgWordLen = rawTokens.map { it.length }.average()
        val choppyPenalty = if (rawTokens.size >= 3 && avgWordLen < 2.6 && bigramHits == 0) 0.20 else 0.0

        val raw = (0.15 + hitRate * 0.65 + bigramBonus + lengthBonus) * scriptPurity -
            fragmentPenalty - choppyPenalty
        return raw.coerceIn(0.0, 1.0)
    }

    private fun scoreThai(text: String): Double {
        val thaiChars = text.count { it in '\u0E00'..'\u0E7F' }
        val nonSpaceChars = text.count { !it.isWhitespace() }.coerceAtLeast(1)
        val scriptPurity = thaiChars.toDouble() / nonSpaceChars
        if (thaiChars == 0 || scriptPurity < 0.5) return 0.05

        // Greedy longest-first match against high-frequency spoken Thai words/particles.
        val stripped = text.filter { it in '\u0E00'..'\u0E7F' }
        if (stripped.isEmpty()) return 0.05
        if (stripped in THAI_FILLERS) return 0.05

        var coveredChars = 0
        var matchedWords = 0
        var hasCoreGrammar = false
        var pos = 0
        while (pos < stripped.length) {
            var matchedLen = 0
            val maxLen = minOf(MAX_THAI_WORD_LEN, stripped.length - pos)
            for (len in maxLen downTo 2) {
                val sub = stripped.substring(pos, pos + len)
                if (sub in THAI_COMMON_WORDS) {
                    matchedLen = len
                    if (sub in THAI_CORE_MARKERS) hasCoreGrammar = true
                    break
                }
            }
            if (matchedLen > 0) {
                coveredChars += matchedLen
                matchedWords++
                pos += matchedLen
            } else {
                pos++
            }
        }

        val coverage = coveredChars.toDouble() / stripped.length
        val coreBonus = if (hasCoreGrammar) 0.14 else 0.0
        val multiWordBonus = when {
            matchedWords >= 3 && coverage >= 0.45 -> 0.12
            matchedWords >= 2 && coverage >= 0.45 -> 0.06
            else -> 0.0
        }

        // Thai Zipformer transliterating English speech often chops syllables with spaces
        // ("เฮา อาร์ ยู ดู อิ้ง ทู เดย์") and uses thanthakhat (์) / ฮ heavily.
        val spaceChunks = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val avgChunkLen = if (spaceChunks.isNotEmpty()) spaceChunks.map { it.length }.average() else 0.0
        val spaceChopPenalty = if (spaceChunks.size >= 3 && avgChunkLen <= 4.2) 0.28 else 0.0

        val translitMarks = stripped.count { it == '\u0E4C' || it == '\u0E2E' } // ์ and ฮ
        val translitPenalty = if (translitMarks > 0 && !hasCoreGrammar) {
            (translitMarks.toDouble() / stripped.length * 1.4).coerceAtMost(0.25)
        } else 0.0

        val raw = (0.12 + coverage * 0.68 + coreBonus + multiWordBonus) * scriptPurity -
            spaceChopPenalty - translitPenalty
        return raw.coerceIn(0.0, 1.0)
    }

    private fun scoreGeneric(text: String, mlKitConfidence: Double): Double {
        val units = meaningfulUnits(text, "")
        val lengthBonus = (units * 0.03).coerceAtMost(0.15)
        return (mlKitConfidence.coerceIn(0.0, 1.0) * 0.85 + lengthBonus).coerceIn(0.0, 1.0)
    }

    private fun meaningfulUnits(text: String, languageCode: String): Int {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return 0
        return if (languageCode.take(2).equals("th", ignoreCase = true)) {
            // Roughly 3.5 Thai characters per spoken word.
            (trimmed.count { it in '\u0E00'..'\u0E7F' } / 3.5).toInt().coerceAtLeast(1)
        } else {
            trimmed.split(Regex("\\s+")).count { it.isNotBlank() }
        }
    }

    private val ENGLISH_FILLERS = setOf(
        "uh", "um", "ah", "er", "hm", "hmm", "mm", "oh", "eh", "huh", "mhm"
    )

    private val ENGLISH_COMMON_WORDS = setOf(
        // Pronouns & determiners
        "i", "me", "my", "mine", "myself", "you", "your", "yours", "yourself",
        "he", "him", "his", "she", "her", "hers", "it", "its", "we", "us", "our", "ours",
        "they", "them", "their", "theirs", "this", "that", "these", "those",
        "a", "an", "the", "some", "any", "all", "every", "each", "many", "much", "more", "most",
        "no", "none", "other", "another", "both", "few", "several",
        // Auxiliaries & contractions
        "am", "is", "are", "was", "were", "be", "been", "being",
        "have", "has", "had", "do", "does", "did", "done",
        "will", "would", "shall", "should", "can", "could", "may", "might", "must",
        "i'm", "you're", "he's", "she's", "it's", "we're", "they're",
        "i've", "you've", "we've", "they've", "i'll", "you'll", "we'll", "they'll",
        "i'd", "you'd", "he'd", "she'd", "we'd", "they'd",
        "don't", "doesn't", "didn't", "can't", "couldn't", "won't", "wouldn't", "shouldn't",
        "isn't", "aren't", "wasn't", "weren't", "haven't", "hasn't", "hadn't",
        "that's", "what's", "where's", "who's", "there's", "here's", "let's",
        // Question words & conjunctions & prepositions
        "what", "where", "when", "why", "who", "whom", "which", "whose", "how",
        "and", "or", "but", "so", "because", "if", "then", "than", "though", "although", "while",
        "in", "on", "at", "to", "for", "from", "with", "without", "about", "by", "of", "off",
        "up", "down", "out", "over", "under", "into", "onto", "through", "between", "after", "before",
        "around", "near", "next", "back", "away", "here", "there", "now", "just", "only", "also",
        "too", "very", "really", "quite", "still", "already", "yet", "ever", "never", "always",
        "sometimes", "often", "soon", "later", "again", "maybe", "perhaps", "well", "not",
        // Common verbs
        "go", "going", "went", "gone", "come", "coming", "came", "get", "getting", "got",
        "make", "making", "made", "take", "taking", "took", "give", "giving", "gave",
        "know", "knowing", "knew", "think", "thinking", "thought", "see", "seeing", "saw",
        "look", "looking", "looked", "want", "wanting", "wanted", "need", "needed",
        "like", "liked", "love", "loved", "use", "using", "used", "find", "found",
        "tell", "told", "ask", "asked", "work", "working", "worked", "call", "called",
        "try", "trying", "tried", "feel", "feeling", "felt", "leave", "left",
        "put", "mean", "keep", "let", "begin", "seem", "help", "helping", "talk", "talking",
        "turn", "start", "starting", "stop", "stopping", "show", "hear", "play", "run",
        "move", "live", "believe", "hold", "bring", "happen", "write", "sit", "stand",
        "pay", "meet", "eat", "eating", "ate", "drink", "drinking", "sleep", "buy", "buying",
        "wait", "waiting", "walk", "walking", "drive", "stay", "check", "open", "close",
        "understand", "speak", "speaking", "say", "saying", "said", "listen", "read", "watch",
        // Common adjectives & nouns & conversational words
        "yes", "yeah", "yep", "nope", "okay", "ok", "sure", "right", "wrong", "true", "false",
        "hello", "hi", "hey", "bye", "goodbye", "please", "thanks", "thank", "sorry", "excuse",
        "welcome", "morning", "afternoon", "evening", "night", "today", "tomorrow", "yesterday",
        "time", "day", "week", "month", "year", "hour", "minute", "second", "moment",
        "good", "great", "nice", "fine", "bad", "better", "best", "worse", "new", "old",
        "big", "small", "little", "long", "short", "high", "low", "hot", "cold", "warm",
        "fast", "slow", "early", "late", "easy", "hard", "ready", "busy", "free", "full",
        "happy", "hungry", "tired", "sick", "beautiful", "delicious", "spicy", "sweet",
        "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
        "hundred", "thousand", "first", "second", "third", "last",
        "people", "person", "man", "woman", "friend", "family", "name", "place", "thing", "way",
        "food", "water", "coffee", "tea", "rice", "beer", "restaurant", "hotel", "room", "house",
        "home", "car", "taxi", "train", "bus", "airport", "beach", "road", "street", "shop",
        "market", "money", "price", "baht", "bill", "menu", "table", "phone", "glasses",
        "english", "thai", "thailand", "language", "translate", "translation", "problem", "question",
        "anything", "something", "nothing", "everything", "someone", "anyone", "everyone"
    )

    private val ENGLISH_COMMON_BIGRAMS = setOf(
        "how are", "are you", "you doing", "i am", "i'm going", "going to", "want to", "need to",
        "have to", "like to", "would you", "could you", "can you", "do you", "did you", "will you",
        "can i", "may i", "could i", "should i", "i want", "i need", "i think", "i know",
        "i have", "i like", "i don't", "don't know", "don't want", "don't worry",
        "thank you", "excuse me", "i'm sorry", "good morning", "good evening", "good night",
        "nice to", "to meet", "meet you", "see you", "how much", "how many", "how long",
        "what is", "what's your", "where is", "where are", "when is", "who is", "why is",
        "this is", "that is", "it is", "there is", "there are", "here is", "let's go",
        "in the", "on the", "at the", "to the", "for the", "of the", "from the", "with the",
        "a little", "a lot", "right now", "of course", "no problem", "all right", "my name",
        "you can", "we can", "we are", "we're going", "they are", "he is", "she is",
        "not sure", "very good", "so much", "too much", "would like", "looking for",
        "wait a", "just a", "one more", "excuse me", "pardon me", "come here", "over there",
        "for me", "with me", "help me", "tell me", "give me", "show me", "let me"
    )

    private val THAI_FILLERS = setOf("อือ", "อืม", "เอ่อ", "อ่า", "ฮะ", "เออ")

    /** High-frequency spoken Thai words, particles, pronouns, verbs, and everyday nouns. */
    private val THAI_COMMON_WORDS = setOf(
        // Polite particles & sentence-final particles
        "ครับ", "ค่ะ", "คะ", "จ้า", "จ้ะ", "นะ", "นะครับ", "นะคะ", "ไหม", "มั้ย", "หรือ", "หรือเปล่า", "เปล่า", "เลย", "ด้วย", "กัน", "ด้วยกัน",
        // Greetings & common phrases
        "สวัสดี", "ขอบคุณ", "ขอโทษ", "ไม่เป็นไร", "สบายดี", "ยินดี", "ลาก่อน", "เจอกัน", "โชคดี",
        // Pronouns
        "ผม", "ฉัน", "ดิฉัน", "หนู", "คุณ", "เธอ", "เขา", "เรา", "พวกเรา", "มัน", "นี่", "นี้", "นั้น", "โน้น", "ใคร", "ทุกคน",
        // Core grammar & negation & tense
        "ไม่", "ไม่ใช่", "ไม่มี", "ไม่ได้", "ได้", "เป็น", "อยู่", "มี", "จะ", "กำลัง", "แล้ว", "ก็", "แต่", "และ", "กับ", "ใน", "ที่", "ของ", "ให้", "ถึง", "จาก", "เพื่อ", "เพราะ", "ถ้า", "เมื่อ", "ตอน", "ก่อน", "หลัง", "ยัง", "เคย", "ต้อง", "ควร", "อาจ", "เกือบ", "แค่", "เพียง", "อีก", "ทั้ง", "ทุก", "บาง", "หลาย",
        // Question words
        "อะไร", "ที่ไหน", "ไหน", "ทำไม", "อย่างไร", "ยังไง", "เมื่อไหร่", "เท่าไหร่", "กี่", "กี่โมง",
        // Common verbs
        "ไป", "มา", "กิน", "ทาน", "ดื่ม", "ทำ", "ทำงาน", "พูด", "บอก", "ถาม", "ตอบ", "ฟัง", "ดู", "เห็น", "มอง", "คิด", "รู้", "รู้จัก", "เข้าใจ", "จำ", "ลืม", "อยาก", "ชอบ", "รัก", "เกลียด", "ช่วย", "รอ", "เดิน", "วิ่ง", "ขับ", "นั่ง", "ยืน", "นอน", "ตื่น", "ซื้อ", "ขาย", "จ่าย", "ใช้", "เอา", "ขอ", "ส่ง", "รับ", "เปิด", "ปิด", "เริ่ม", "หยุด", "กลับ", "ออก", "เข้า", "ขึ้น", "ลง", "ใส่", "ถอด", "ลอง", "เลือก", "เปลี่ยน", "หา", "เจอ", "เล่น", "อ่าน", "เขียน", "เรียน", "สอน", "พัก", "เที่ยว", "แปล",
        // Common adjectives & adverbs
        "ดี", "มาก", "น้อย", "ใหญ่", "เล็ก", "ยาว", "สั้น", "สูง", "ต่ำ", "ร้อน", "หนาว", "เย็น", "อุ่น", "อร่อย", "เผ็ด", "หวาน", "เค็ม", "เปรี้ยว", "สวย", "หล่อ", "เก่ง", "น่ารัก", "ใหม่", "เก่า", "เร็ว", "ช้า", "ง่าย", "ยาก", "แพง", "ถูก", "ใกล้", "ไกล", "จริง", "จริงๆ", "ใช่", "ผิด", "พร้อม", "ว่าง", "ยุ่ง", "เหนื่อย", "หิว", "ง่วง", "ป่วย", "เจ็บ", "สนุก", "เบื่อ", "ดีใจ", "เสียใจ", "หน่อย", "นิดหน่อย", "ที่สุด", "เหมือนกัน", "ปกติ", "พิเศษ",
        // Time & numbers
        "วันนี้", "พรุ่งนี้", "เมื่อวาน", "ตอนนี้", "เดี๋ยวนี้", "เดี๋ยว", "สักครู่", "เวลา", "วัน", "คืน", "เช้า", "กลางวัน", "บ่าย", "เย็น", "ดึก", "สัปดาห์", "อาทิตย์", "เดือน", "ปี", "ชั่วโมง", "นาที",
        "หนึ่ง", "สอง", "สาม", "สี่", "ห้า", "หก", "เจ็ด", "แปด", "เก้า", "สิบ", "ร้อย", "พัน", "หมื่น",
        // Everyday nouns
        "คน", "เพื่อน", "ครอบครัว", "พ่อ", "แม่", "พี่", "น้อง", "ลูก", "ชื่อ", "บ้าน", "ห้อง", "โรงแรม", "ร้าน", "ร้านอาหาร", "ตลาด", "ถนน", "รถ", "แท็กซี่", "รถไฟ", "สนามบิน", "ทะเล", "ชายหาด", "เมือง", "ประเทศ", "ไทย", "อังกฤษ", "ภาษา", "อาหาร", "ข้าว", "น้ำ", "กาแฟ", "ชา", "เบียร์", "เมนู", "โต๊ะ", "เงิน", "บาท", "ราคา", "บิล", "งาน", "โทรศัพท์", "แว่นตา", "เรื่อง", "ปัญหา", "คำถาม", "ทาง", "ซ้าย", "ขวา", "ตรงไป", "อากาศ"
    )

    /** Unmistakable native Thai grammar/politeness markers that almost never appear in English transliteration. */
    private val THAI_CORE_MARKERS = setOf(
        "ครับ", "ค่ะ", "คะ", "ไหม", "มั้ย", "ไม่", "ไม่ใช่", "ไม่มี", "ไม่ได้", "ได้",
        "สวัสดี", "ขอบคุณ", "ขอโทษ", "สบายดี", "ไม่เป็นไร",
        "อะไร", "ที่ไหน", "ทำไม", "ยังไง", "เท่าไหร่", "เมื่อไหร่",
        "วันนี้", "พรุ่งนี้", "เมื่อวาน", "ตอนนี้",
        "อยู่", "เป็น", "แล้ว", "อยาก", "ต้อง", "ช่วย", "หน่อย", "นะครับ", "นะคะ", "ด้วยกัน"
    )

    private val MAX_THAI_WORD_LEN = THAI_COMMON_WORDS.maxOf { it.length }
}
