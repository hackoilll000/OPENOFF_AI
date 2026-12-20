package com.example.core.audio

import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

/**
 * Pure-Kotlin speech normalizer and English Grapheme-to-Phoneme (G2P) IPA converter
 * for offline Piper (VITS) and Kokoro ONNX voice models.
 *
 * Fixes the root cause of gibberish/random-alphabet TTS output when raw English spelling
 * is fed directly into an IPA `phoneme_id_map`. Also provides clean sentence chunking
 * and anti-pop fade envelopes for glitch-free `AudioTrack` playback.
 */
object TextToPhonemeConverter {

    private val ONES = arrayOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
        "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen",
        "seventeen", "eighteen", "nineteen",
    )

    private val TENS = arrayOf(
        "", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety",
    )

    private val ABBREVIATIONS = listOf(
        Regex("\\bMr\\.", RegexOption.IGNORE_CASE) to "mister",
        Regex("\\bMrs\\.", RegexOption.IGNORE_CASE) to "missus",
        Regex("\\bMs\\.", RegexOption.IGNORE_CASE) to "miz",
        Regex("\\bDr\\.", RegexOption.IGNORE_CASE) to "doctor",
        Regex("\\bProf\\.", RegexOption.IGNORE_CASE) to "professor",
        Regex("\\bSt\\.", RegexOption.IGNORE_CASE) to "saint",
        Regex("\\betc\\.", RegexOption.IGNORE_CASE) to "et cetera",
        Regex("\\be\\.g\\.", RegexOption.IGNORE_CASE) to "for example",
        Regex("\\bi\\.e\\.", RegexOption.IGNORE_CASE) to "that is",
        Regex("\\bvs\\.", RegexOption.IGNORE_CASE) to "versus",
        Regex("\\bAI\\b") to "A I",
        Regex("\\bAPI\\b") to "A P I",
        Regex("\\bURL\\b") to "U R L",
        Regex("\\bUSB\\b") to "U S B",
        Regex("\\bRAM\\b") to "ram",
        Regex("\\bCPU\\b") to "C P U",
        Regex("\\bGPU\\b") to "G P U",
        Regex("\\bAPK\\b") to "A P K",
        Regex("\\bTTS\\b") to "text to speech",
        Regex("\\bSTT\\b") to "speech to text",
        Regex("\\bLLM\\b") to "large language model",
        Regex("\\bONNX\\b", RegexOption.IGNORE_CASE) to "onyx",
        Regex("\\bGGUF\\b", RegexOption.IGNORE_CASE) to "G G U F",
        Regex("\\bWi-Fi\\b", RegexOption.IGNORE_CASE) to "wifi",
        Regex("\\bOK\\b") to "okay",
    )

    // High-frequency English word -> IPA dictionary (broad General American / Piper compatible)
    private val LEXICON: Map<String, String> = mapOf(
        "a" to "ə",
        "an" to "æn",
        "the" to "ðə",
        "and" to "ænd",
        "or" to "ɔɹ",
        "but" to "bʌt",
        "if" to "ɪf",
        "of" to "ʌv",
        "to" to "tuː",
        "in" to "ɪn",
        "on" to "ɑn",
        "at" to "æt",
        "for" to "fɔɹ",
        "from" to "fɹʌm",
        "with" to "wɪθ",
        "without" to "wɪðaʊt",
        "by" to "baɪ",
        "as" to "æz",
        "is" to "ɪz",
        "am" to "æm",
        "are" to "ɑɹ",
        "was" to "wʌz",
        "were" to "wɜːɹ",
        "be" to "biː",
        "been" to "bɪn",
        "being" to "biːɪŋ",
        "have" to "hæv",
        "has" to "hæz",
        "had" to "hæd",
        "do" to "duː",
        "does" to "dʌz",
        "did" to "dɪd",
        "done" to "dʌn",
        "will" to "wɪl",
        "would" to "wʊd",
        "could" to "kʊd",
        "should" to "ʃʊd",
        "can" to "kæn",
        "cannot" to "kænɑt",
        "may" to "meɪ",
        "might" to "maɪt",
        "must" to "mʌst",
        "shall" to "ʃæl",
        "i" to "aɪ",
        "you" to "juː",
        "your" to "jʊɹ",
        "yours" to "jʊɹz",
        "he" to "hiː",
        "him" to "hɪm",
        "his" to "hɪz",
        "she" to "ʃiː",
        "her" to "hɜːɹ",
        "it" to "ɪt",
        "its" to "ɪts",
        "we" to "wiː",
        "us" to "ʌs",
        "our" to "aʊɹ",
        "they" to "ðeɪ",
        "them" to "ðɛm",
        "their" to "ðɛɹ",
        "this" to "ðɪs",
        "that" to "ðæt",
        "these" to "ðiːz",
        "those" to "ðoʊz",
        "what" to "wʌt",
        "which" to "wɪtʃ",
        "who" to "huː",
        "whom" to "huːm",
        "where" to "wɛɹ",
        "when" to "wɛn",
        "why" to "waɪ",
        "how" to "haʊ",
        "all" to "ɔːl",
        "some" to "sʌm",
        "any" to "ɛni",
        "many" to "mɛni",
        "much" to "mʌtʃ",
        "more" to "mɔɹ",
        "most" to "moʊst",
        "no" to "noʊ",
        "not" to "nɑt",
        "none" to "nʌn",
        "yes" to "jɛs",
        "yeah" to "jæ",
        "okay" to "oʊkeɪ",
        "hello" to "həloʊ",
        "hi" to "haɪ",
        "hey" to "heɪ",
        "welcome" to "wɛlkəm",
        "please" to "pliːz",
        "thank" to "θæŋk",
        "thanks" to "θæŋks",
        "sorry" to "sɑɹi",
        "good" to "ɡʊd",
        "great" to "ɡɹeɪt",
        "best" to "bɛst",
        "better" to "bɛtɚ",
        "new" to "nuː",
        "old" to "oʊld",
        "fast" to "fæst",
        "slow" to "sloʊ",
        "big" to "bɪɡ",
        "small" to "smɔːl",
        "high" to "haɪ",
        "low" to "loʊ",
        "right" to "ɹaɪt",
        "left" to "lɛft",
        "true" to "tɹuː",
        "false" to "fɔːls",
        "here" to "hɪɹ",
        "there" to "ðɛɹ",
        "now" to "naʊ",
        "then" to "ðɛn",
        "today" to "tədeɪ",
        "tomorrow" to "təmɑɹoʊ",
        "time" to "taɪm",
        "day" to "deɪ",
        "night" to "naɪt",
        "year" to "jɪɹ",
        "one" to "wʌn",
        "two" to "tuː",
        "three" to "θɹiː",
        "four" to "fɔɹ",
        "five" to "faɪv",
        "six" to "sɪks",
        "seven" to "sɛvən",
        "eight" to "eɪt",
        "nine" to "naɪn",
        "ten" to "tɛn",
        "zero" to "zɪɹoʊ",
        "hundred" to "hʌndɹəd",
        "thousand" to "θaʊzənd",
        "million" to "mɪljən",
        "first" to "fɜːɹst",
        "second" to "sɛkənd",
        "third" to "θɜːɹd",
        "other" to "ʌðɚ",
        "another" to "ənʌðɚ",
        "about" to "əbaʊt",
        "above" to "əbʌv",
        "after" to "æftɚ",
        "again" to "əɡɛn",
        "against" to "əɡɛnst",
        "also" to "ɔːlsoʊ",
        "always" to "ɔːlweɪz",
        "never" to "nɛvɚ",
        "just" to "dʒʌst",
        "only" to "oʊnli",
        "very" to "vɛɹi",
        "really" to "ɹɪli",
        "like" to "laɪk",
        "know" to "noʊ",
        "known" to "noʊn",
        "think" to "θɪŋk",
        "thought" to "θɔːt",
        "make" to "meɪk",
        "made" to "meɪd",
        "take" to "teɪk",
        "give" to "ɡɪv",
        "get" to "ɡɛt",
        "got" to "ɡɑt",
        "go" to "ɡoʊ",
        "going" to "ɡoʊɪŋ",
        "gone" to "ɡɔːn",
        "come" to "kʌm",
        "came" to "keɪm",
        "see" to "siː",
        "look" to "lʊk",
        "use" to "juːz",
        "used" to "juːzd",
        "using" to "juːzɪŋ",
        "find" to "faɪnd",
        "found" to "faʊnd",
        "tell" to "tɛl",
        "say" to "seɪ",
        "said" to "sɛd",
        "work" to "wɜːɹk",
        "working" to "wɜːɹkɪŋ",
        "need" to "niːd",
        "want" to "wɑnt",
        "help" to "hɛlp",
        "ready" to "ɹɛdi",
        "start" to "stɑɹt",
        "stop" to "stɑp",
        "open" to "oʊpən",
        "close" to "kloʊz",
        "run" to "ɹʌn",
        "running" to "ɹʌnɪŋ",
        "read" to "ɹiːd",
        "write" to "ɹaɪt",
        "speak" to "spiːk",
        "voice" to "vɔɪs",
        "sound" to "saʊnd",
        "audio" to "ɔːdioʊ",
        "text" to "tɛkst",
        "model" to "mɑdəl",
        "offline" to "ɔːflaɪn",
        "online" to "ɑnlaɪn",
        "device" to "dɪvaɪs",
        "phone" to "foʊn",
        "image" to "ɪmɪdʒ",
        "video" to "vɪdioʊ",
        "camera" to "kæmɹə",
        "object" to "ɑbdʒɛkt",
        "file" to "faɪl",
        "error" to "ɛɹɚ",
        "people" to "piːpəl",
        "person" to "pɜːɹsən",
        "world" to "wɜːɹld",
        "life" to "laɪf",
        "love" to "lʌv",
        "water" to "wɔːtɚ",
        "because" to "bɪkɔːz",
        "before" to "bɪfɔɹ",
        "between" to "bɪtwiːn",
        "through" to "θɹuː",
        "over" to "oʊvɚ",
        "under" to "ʌndɚ",
        "into" to "ɪntuː",
        "out" to "aʊt",
        "up" to "ʌp",
        "down" to "daʊn",
        "back" to "bæk",
        "off" to "ɔːf",
        "once" to "wʌns",
        "twice" to "twaɪs",
        "every" to "ɛvɹi",
        "something" to "sʌmθɪŋ",
        "nothing" to "nʌθɪŋ",
        "everything" to "ɛvɹiθɪŋ",
        "anything" to "ɛniθɪŋ",
        "question" to "kwɛstʃən",
        "answer" to "ænsɚ",
        "system" to "sɪstəm",
        "local" to "loʊkəl",
        "memory" to "mɛmɚi",
        "speed" to "spiːd",
        "download" to "daʊnloʊd",
        "ready." to "ɹɛdi.",
        "onyx" to "ɑnɪks",
    )

    /**
     * Cleans markdown, expands numbers/symbols/abbreviations, and normalizes punctuation
     * so TTS speaks natural English instead of reading stray punctuation or random symbols.
     */
    fun normalizeForSpeech(raw: String): String {
        if (raw.isBlank()) return ""
        var text = raw
            // Strip fenced code blocks content label gently
            .replace(Regex("```[\\s\\S]*?```"), " code block. ")
            .replace(Regex("`([^`]*)`"), "$1")
            // Strip markdown formatting symbols
            .replace(Regex("\\*\\*([^*]+)\\*\\*"), "$1")
            .replace(Regex("\\*([^*]+)\\*"), "$1")
            .replace(Regex("#{1,6}\\s*"), "")
            .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
            // Normalize smart quotes / dashes
            .replace('’', '\'')
            .replace('‘', '\'')
            .replace('“', '"')
            .replace('”', '"')
            .replace('—', ',')
            .replace('–', ',')
            .replace("…", ".")
            .replace("&", " and ")
            .replace("%", " percent ")
            .replace("+", " plus ")
            .replace("=", " equals ")
            .replace("@", " at ")
            .replace("$", " dollars ")

        for ((pattern, replacement) in ABBREVIATIONS) {
            text = text.replace(pattern, replacement)
        }

        // Expand integers up to 9999 into spoken words
        text = Regex("\\b\\d{1,4}\\b").replace(text) { m ->
            val n = m.value.toIntOrNull() ?: return@replace m.value
            numberToWords(n)
        }

        // Expand decimals like "3.5"
        text = Regex("(\\d+)\\.(\\d+)").replace(text) { m ->
            "${m.groupValues[1]} point ${m.groupValues[2].map { it }.joinToString(" ")}"
        }

        // Strip emojis / exotic non-speech symbols while keeping letters, digits, spaces, and basic punctuation
        val sb = StringBuilder(text.length)
        for (ch in text) {
            when {
                ch.isLetterOrDigit() || ch == ' ' || ch == '.' || ch == ',' || ch == '?' || ch == '!' ||
                    ch == ';' || ch == ':' || ch == '\'' || ch == '-' -> sb.append(ch)
                ch == '\n' || ch == '\r' || ch == '\t' -> sb.append(' ')
                else -> sb.append(' ')
            }
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    /**
     * Splits text into natural sentence/clause chunks (<= [maxChars]) so neural TTS models
     * do not truncate, skip words, or distort prosody on long paragraphs.
     */
    fun splitIntoSentenceChunks(raw: String, maxChars: Int = 180): List<String> {
        val cleaned = normalizeForSpeech(raw)
        if (cleaned.isBlank()) return emptyList()
        val rawSentences = cleaned.split(Regex("(?<=[.!?])\\s+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val out = ArrayList<String>()
        for (sent in rawSentences) {
            if (sent.length <= maxChars) {
                out.add(sent)
                continue
            }
            val clauses = sent.split(Regex("(?<=[,;:])\\s+"))
            val buf = StringBuilder()
            for (clause in clauses) {
                val c = clause.trim()
                if (c.isEmpty()) continue
                if (buf.isNotEmpty() && buf.length + 1 + c.length > maxChars) {
                    out.add(buf.toString())
                    buf.clear()
                }
                if (c.length > maxChars) {
                    // Hard wrap on word boundary
                    for (word in c.split(' ')) {
                        if (buf.isNotEmpty() && buf.length + 1 + word.length > maxChars) {
                            out.add(buf.toString())
                            buf.clear()
                        }
                        if (buf.isNotEmpty()) buf.append(' ')
                        buf.append(word)
                    }
                } else {
                    if (buf.isNotEmpty()) buf.append(' ')
                    buf.append(c)
                }
            }
            if (buf.isNotEmpty()) out.add(buf.toString())
        }
        return out
    }

    /**
     * Converts normalized English text into broad IPA phonemes suitable for Piper & Kokoro.
     */
    fun toIpaPhonemes(text: String): String {
        val normalized = normalizeForSpeech(text).lowercase(Locale.US)
        if (normalized.isBlank()) return ""
        val out = StringBuilder(normalized.length * 2)
        val tokens = Regex("[a-z']+|[.,!?;:]").findAll(normalized)
        for (match in tokens) {
            val tok = match.value
            if (tok.length == 1 && tok[0] in ".,!?;:") {
                if (out.isNotEmpty() && out.last() == ' ') out.deleteCharAt(out.length - 1)
                out.append(tok).append(' ')
            } else {
                val cleanWord = tok.trim('\'')
                if (cleanWord.isEmpty()) continue
                val ipa = LEXICON[cleanWord] ?: wordToIpaFallback(cleanWord)
                out.append(ipa).append(' ')
            }
        }
        return out.toString().trim()
    }

    /**
     * Encodes text to token/phoneme IDs using a model's `phoneme_id_map` / `vocab`.
     * Automatically detects whether the map contains IPA symbols or ASCII characters
     * and gracefully maps multi-char sequences, single chars, and ASCII fallbacks.
     */
    fun encodeToModelIds(
        text: String,
        charMap: Map<Char, Long>,
        multiMap: Map<String, Long> = emptyMap(),
        isKokoro: Boolean = false,
    ): LongArray {
        val usesIpa = charMap.keys.any { it in IPA_DETECT_CHARS } ||
            multiMap.keys.any { k -> k.any { it in IPA_DETECT_CHARS } }
        val phonemeStream = if (usesIpa) toIpaPhonemes(text) else text.lowercase(Locale.US)
        if (phonemeStream.isBlank()) return longArrayOf()

        val pad = charMap['_'] ?: multiMap["<pad>"] ?: 0L
        val space = charMap[' '] ?: multiMap[" "] ?: if (isKokoro) 16L else 3L
        val bos = charMap['^'] ?: multiMap["<bos>"] ?: 1L
        val eos = charMap['$'] ?: multiMap["<eos>"] ?: 2L

        val out = ArrayList<Long>(phonemeStream.length * 2 + 4)
        if (isKokoro) out.add(0L) else {
            out.add(bos)
            out.add(pad)
        }

        var i = 0
        while (i < phonemeStream.length) {
            var matchedId: Long? = null
            var consumed = 1

            // Prefer longest matching multi-char phoneme token (e.g., "tʃ", "dʒ", "iː", "eɪ")
            for (len in 3 downTo 2) {
                if (i + len <= phonemeStream.length) {
                    val sub = phonemeStream.substring(i, i + len)
                    val id = multiMap[sub]
                    if (id != null) {
                        matchedId = id
                        consumed = len
                        break
                    }
                }
            }

            if (matchedId == null) {
                val ch = phonemeStream[i]
                matchedId = when {
                    ch.isWhitespace() -> space
                    else -> charMap[ch]
                        ?: multiMap[ch.toString()]
                        ?: IPA_ASCII_FALLBACK[ch]?.let { alt -> charMap[alt] ?: multiMap[alt.toString()] }
                }
            }

            if (matchedId != null) {
                out.add(matchedId)
                if (!isKokoro) out.add(pad)
            }
            i += consumed
        }

        if (isKokoro) out.add(0L) else out.add(eos)
        return out.toLongArray()
    }

    /**
     * Applies a gentle cosine fade-in and fade-out to avoid audible clicks/pops between sentence chunks.
     */
    fun applyFadeEnvelope(samples: ShortArray, sampleRate: Int, fadeMs: Int = 18): ShortArray {
        val fadeSamples = ((sampleRate * fadeMs) / 1000).coerceIn(1, samples.size / 4 + 1)
        if (samples.size < fadeSamples * 2) return samples
        for (i in 0 until fadeSamples) {
            val gain = (0.5 * (1.0 - kotlin.math.cos(PI * i / fadeSamples))).toFloat()
            samples[i] = (samples[i] * gain).toInt().toShort()
            val tailIdx = samples.size - 1 - i
            samples[tailIdx] = (samples[tailIdx] * gain).toInt().toShort()
        }
        return samples
    }

    /**
     * Rule-based English grapheme-to-phoneme fallback producing broad IPA.
     */
    internal fun wordToIpaFallback(word: String): String {
        val w = word.lowercase(Locale.US)
        if (w.isEmpty()) return ""
        val sb = StringBuilder(w.length * 2)
        val hasSilentE = w.length >= 4 && w.endsWith('e') && !w.endsWith("ee") &&
            w[w.length - 2] !in "aeiouy" && w[w.length - 3] in "aeiou"
        val limit = if (hasSilentE) w.length - 1 else w.length
        var i = 0
        while (i < limit) {
            val rem = limit - i
            val c = w[i]
            val next = if (i + 1 < w.length) w[i + 1] else ' '
            val prev = if (i > 0) w[i - 1] else ' '

            when {
                // Trigraphs / common suffixes
                rem >= 4 && w.startsWith("tion", i) -> { sb.append("ʃən"); i += 4 }
                rem >= 4 && w.startsWith("sion", i) -> { sb.append("ʒən"); i += 4 }
                rem >= 4 && w.startsWith("ough", i) -> { sb.append("oʊ"); i += 4 }
                rem >= 4 && w.startsWith("eigh", i) -> { sb.append("eɪ"); i += 4 }
                rem >= 3 && w.startsWith("igh", i) -> { sb.append("aɪ"); i += 3 }
                rem >= 3 && w.startsWith("tch", i) -> { sb.append("tʃ"); i += 3 }
                rem >= 3 && w.startsWith("dge", i) -> { sb.append("dʒ"); i += 3 }
                rem >= 3 && w.startsWith("ing", i) && i + 3 == w.length -> { sb.append("ɪŋ"); i += 3 }

                // Consonant digraphs
                rem >= 2 && c == 's' && next == 'h' -> { sb.append("ʃ"); i += 2 }
                rem >= 2 && c == 'c' && next == 'h' -> { sb.append("tʃ"); i += 2 }
                rem >= 2 && c == 't' && next == 'h' -> { sb.append("θ"); i += 2 }
                rem >= 2 && c == 'p' && next == 'h' -> { sb.append("f"); i += 2 }
                rem >= 2 && c == 'w' && next == 'h' -> { sb.append("w"); i += 2 }
                rem >= 2 && c == 'n' && next == 'g' -> { sb.append("ŋ"); i += 2 }
                rem >= 2 && c == 'c' && next == 'k' -> { sb.append("k"); i += 2 }
                rem >= 2 && c == 'q' && next == 'u' -> { sb.append("kw"); i += 2 }
                rem >= 2 && c == 'k' && next == 'n' && i == 0 -> { sb.append("n"); i += 2 }
                rem >= 2 && c == 'w' && next == 'r' && i == 0 -> { sb.append("ɹ"); i += 2 }

                // Vowel digraphs & r-controlled vowels
                rem >= 2 && c == 'e' && next == 'e' -> { sb.append("iː"); i += 2 }
                rem >= 2 && c == 'e' && next == 'a' -> { sb.append("iː"); i += 2 }
                rem >= 2 && c == 'o' && next == 'o' -> { sb.append("uː"); i += 2 }
                rem >= 2 && c == 'a' && next == 'i' -> { sb.append("eɪ"); i += 2 }
                rem >= 2 && c == 'a' && next == 'y' -> { sb.append("eɪ"); i += 2 }
                rem >= 2 && c == 'o' && next == 'i' -> { sb.append("ɔɪ"); i += 2 }
                rem >= 2 && c == 'o' && next == 'y' -> { sb.append("ɔɪ"); i += 2 }
                rem >= 2 && c == 'o' && next == 'u' -> { sb.append("aʊ"); i += 2 }
                rem >= 2 && c == 'o' && next == 'w' -> { sb.append("oʊ"); i += 2 }
                rem >= 2 && c == 'o' && next == 'a' -> { sb.append("oʊ"); i += 2 }
                rem >= 2 && c == 'a' && next == 'u' -> { sb.append("ɔː"); i += 2 }
                rem >= 2 && c == 'a' && next == 'w' -> { sb.append("ɔː"); i += 2 }
                rem >= 2 && c == 'a' && next == 'r' -> { sb.append("ɑɹ"); i += 2 }
                rem >= 2 && c == 'o' && next == 'r' -> { sb.append("ɔɹ"); i += 2 }
                rem >= 2 && (c == 'e' || c == 'i' || c == 'u') && next == 'r' -> { sb.append("ɚ"); i += 2 }

                // Skip doubled consonants (e.g. "tt" -> "t")
                rem >= 2 && c == next && c !in "aeiou" -> { i++ }

                // Single letters
                c == 'a' -> { sb.append(if (hasSilentE && i == limit - 2) "eɪ" else "æ"); i++ }
                c == 'e' -> { sb.append(if (hasSilentE && i == limit - 2) "iː" else "ɛ"); i++ }
                c == 'i' -> { sb.append(if (hasSilentE && i == limit - 2) "aɪ" else "ɪ"); i++ }
                c == 'o' -> { sb.append(if (hasSilentE && i == limit - 2) "oʊ" else "ɑ"); i++ }
                c == 'u' -> { sb.append(if (hasSilentE && i == limit - 2) "juː" else "ʌ"); i++ }
                c == 'y' -> {
                    sb.append(if (i == 0) "j" else if (i == w.length - 1 && w.length >= 3) "i" else "aɪ")
                    i++
                }
                c == 'c' -> { sb.append(if (next in "eiy") "s" else "k"); i++ }
                c == 'g' -> { sb.append(if (next in "eiy") "dʒ" else "ɡ"); i++ }
                c == 'j' -> { sb.append("dʒ"); i++ }
                c == 'q' -> { sb.append("k"); i++ }
                c == 'r' -> { sb.append("ɹ"); i++ }
                c == 'x' -> { sb.append("ks"); i++ }
                c == 's' && prev in "aeiou" && (next in "aeiou" || next == ' ') -> { sb.append("z"); i++ }
                else -> { sb.append(c); i++ }
            }
        }
        return sb.toString()
    }

    private fun numberToWords(n: Int): String = when {
        n < 0 -> "minus ${numberToWords(-n)}"
        n < 20 -> ONES[n]
        n < 100 -> {
            val rem = n % 10
            if (rem == 0) TENS[n / 10] else "${TENS[n / 10]} ${ONES[rem]}"
        }
        n < 1000 -> {
            val rem = n % 100
            if (rem == 0) "${ONES[n / 100]} hundred" else "${ONES[n / 100]} hundred ${numberToWords(rem)}"
        }
        else -> {
            val rem = n % 1000
            if (rem == 0) "${numberToWords(n / 1000)} thousand" else "${numberToWords(n / 1000)} thousand ${numberToWords(rem)}"
        }
    }

    private val IPA_DETECT_CHARS = setOf('ə', 'ɪ', 'ɛ', 'æ', 'ɑ', 'ɔ', 'ʊ', 'ʌ', 'ʃ', 'ʒ', 'θ', 'ð', 'ŋ', 'ɹ', 'ɚ', 'ɡ', 'ː')

    private val IPA_ASCII_FALLBACK: Map<Char, Char> = mapOf(
        'ɡ' to 'g',
        'ɹ' to 'r',
        'ə' to 'a',
        'ɪ' to 'i',
        'ɛ' to 'e',
        'æ' to 'a',
        'ɑ' to 'a',
        'ɔ' to 'o',
        'ʊ' to 'u',
        'ʌ' to 'u',
        'ʃ' to 's',
        'ʒ' to 'z',
        'θ' to 't',
        'ð' to 'd',
        'ŋ' to 'n',
        'ɚ' to 'r',
        'ɜ' to 'e',
    )
}
