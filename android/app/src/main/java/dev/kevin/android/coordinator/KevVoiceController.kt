package dev.kevin.android.coordinator

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Normalizes markdown-heavy agent/coordinator responses into clean, concise spoken text
 * suitable for Android TextToSpeech.
 */
object KevSpeechSanitizer {

    const val MAX_SPEECH_LENGTH = 600

    private val KEV_ACTION_BLOCK_REGEX = Regex(
        pattern = """<kev_action\b[^>]*>.*?</kev_action>""",
        options = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val ORPHAN_KEV_ACTION_TAG_REGEX = Regex(
        pattern = """</?kev_action\b[^>]*>""",
        options = setOf(RegexOption.IGNORE_CASE),
    )
    private val FENCED_CODE_REGEX = Regex(
        pattern = """```[^\n]*\n?.*?```|~~~[^\n]*\n?.*?~~~""",
        options = setOf(RegexOption.DOT_MATCHES_ALL),
    )
    private val UNCLOSED_FENCED_CODE_REGEX = Regex(
        pattern = """```[^\n]*\n?.*$|~~~[^\n]*\n?.*$""",
        options = setOf(RegexOption.DOT_MATCHES_ALL),
    )
    private val MARKDOWN_IMAGE_REGEX = Regex("""!\[([^\]]*)]\([^)]*\)""")
    private val MARKDOWN_LINK_REGEX = Regex("""\[([^\]]+)]\([^)]+\)""")
    private val INLINE_CODE_REGEX = Regex("""`([^`]+)`""")
    private val HEADING_PREFIX_REGEX = Regex("""(?m)^\s{0,3}#{1,6}\s+""")
    private val BLOCKQUOTE_PREFIX_REGEX = Regex("""(?m)^\s{0,3}>\s?""")
    private val LIST_BULLET_REGEX = Regex("""(?m)^\s{0,3}(?:[-*+]|\d+\.)\s+""")
    private val BOLD_ITALIC_STAR_REGEX = Regex("""\*\*\*([^*]+)\*\*\*""")
    private val BOLD_STAR_REGEX = Regex("""\*\*([^*]+)\*\*""")
    private val BOLD_UNDERSCORE_REGEX = Regex("""__([^_]+)__""")
    private val STRIKE_REGEX = Regex("""~~([^~]+)~~""")
    private val ITALIC_STAR_REGEX = Regex("""\*([^*\n]+)\*""")
    private val ITALIC_UNDERSCORE_REGEX = Regex("""(^|[\s(\["'])_([^_\n]+)_(?=$|[\s.,!?;:)\]"'])""")
    private val MARKDOWN_TABLE_ROW_REGEX = Regex("""(?m)^\s*\|.*\|\s*$""")
    private val UNIFIED_DIFF_LINE_REGEX = Regex("""(?m)^(?:diff --git .*|index [0-9a-f]+\.\.[0-9a-f]+.*|--- [ab]/.*|\+\+\+ [ab]/.*|@@ -\d+(?:,\d+)? \+\d+(?:,\d+)? @@.*)$""")
    private val PHONETIC_RULES: List<Pair<Regex, String>> = listOf(
        Regex("""\bcmux\b""", RegexOption.IGNORE_CASE) to "see-mux",
        Regex("""\bkevind\b""", RegexOption.IGNORE_CASE) to "kevin-dee",
        Regex("""\bagy\b""", RegexOption.IGNORE_CASE) to "aggy",
        Regex("""\bSSH\b""") to "S S H",
        Regex("""\bPR\b""") to "P R",
        Regex("""\bPRs\b""") to "P Rs",
        Regex("""\bAPI\b""") to "A P I",
        Regex("""\bURL\b""") to "U R L",
        Regex("""\bAPK\b""") to "A P K",
        Regex("""\bTTS\b""") to "T T S",
        Regex("""\bCI\b""") to "C I",
        Regex("""\bUI\b""") to "U I",
        Regex("""\bJSON\b""", RegexOption.IGNORE_CASE) to "Jason",
    )
    private val WHITESPACE_REGEX = Regex("""\s+""")

    fun sanitizeForSpeech(markdownText: String): String =
        sanitizeForSpeech(markdownText, MAX_SPEECH_LENGTH)

    fun sanitizeForSpeech(markdownText: String, maxLength: Int): String {
        if (markdownText.isBlank() || maxLength <= 0) return ""

        var cleaned = markdownText
        cleaned = KEV_ACTION_BLOCK_REGEX.replace(cleaned, " ")
        cleaned = ORPHAN_KEV_ACTION_TAG_REGEX.replace(cleaned, " ")
        cleaned = FENCED_CODE_REGEX.replace(cleaned, " ")
        cleaned = UNCLOSED_FENCED_CODE_REGEX.replace(cleaned, " ")
        cleaned = MARKDOWN_TABLE_ROW_REGEX.replace(cleaned, " ")
        cleaned = UNIFIED_DIFF_LINE_REGEX.replace(cleaned, " ")
        cleaned = MARKDOWN_IMAGE_REGEX.replace(cleaned) { match ->
            match.groupValues[1].ifBlank { "" }
        }
        cleaned = MARKDOWN_LINK_REGEX.replace(cleaned, "$1")
        cleaned = INLINE_CODE_REGEX.replace(cleaned, "$1")
        cleaned = cleaned.replace("`", "")
        cleaned = HEADING_PREFIX_REGEX.replace(cleaned, "")
        cleaned = BLOCKQUOTE_PREFIX_REGEX.replace(cleaned, "")
        cleaned = LIST_BULLET_REGEX.replace(cleaned, "")
        cleaned = BOLD_ITALIC_STAR_REGEX.replace(cleaned, "$1")
        cleaned = BOLD_STAR_REGEX.replace(cleaned, "$1")
        cleaned = BOLD_UNDERSCORE_REGEX.replace(cleaned, "$1")
        cleaned = STRIKE_REGEX.replace(cleaned, "$1")
        cleaned = ITALIC_STAR_REGEX.replace(cleaned, "$1")
        cleaned = ITALIC_UNDERSCORE_REGEX.replace(cleaned, "$1$2")
        for ((pattern, spoken) in PHONETIC_RULES) {
            cleaned = pattern.replace(cleaned, spoken)
        }
        cleaned = WHITESPACE_REGEX.replace(cleaned, " ").trim()

        if (cleaned.length <= maxLength) return cleaned
        if (maxLength <= 3) return cleaned.take(maxLength)

        val cutoff = maxLength - 3
        val candidate = cleaned.substring(0, cutoff)
        val lastBreak = candidate.lastIndexOf(' ')
        val trimmed = if (lastBreak >= cutoff / 2) {
            candidate.substring(0, lastBreak).trimEnd()
        } else {
            candidate.trimEnd()
        }
        return "$trimmed..."
    }
}

/**
 * Thin Android TextToSpeech wrapper supporting instant barge-in flushing and clean lifecycle
 * management for Kev Chat and Hands-Free Drive Mode.
 */
class KevVoiceController(
    context: Context,
    private val onSpeakingChanged: (Boolean) -> Unit,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val utteranceCounter = AtomicInteger(0)

    private var tts: TextToSpeech? = null
    private var isReady: Boolean = false
    private var isShutDown: Boolean = false
    private var currentUtteranceId: String? = null
    private var pendingSpeech: String? = null
    private var speechRate: Float = 1.0f

    init {
        val instance = TextToSpeech(appContext) { status ->
            onTtsInitialized(status)
        }
        synchronized(lock) {
            if (isShutDown) {
                runCatching { instance.shutdown() }
            } else {
                tts = instance
            }
        }
    }

    private fun onTtsInitialized(status: Int) {
        val speechToRun: String?
        synchronized(lock) {
            if (isShutDown) {
                runCatching { tts?.shutdown() }
                tts = null
                return
            }
            val engine = tts ?: return
            if (status != TextToSpeech.SUCCESS) {
                isReady = false
                pendingSpeech = null
                notifySpeaking(false)
                return
            }
            val defaultResult = runCatching { engine.setLanguage(Locale.getDefault()) }.getOrDefault(TextToSpeech.LANG_MISSING_DATA)
            if (defaultResult == TextToSpeech.LANG_MISSING_DATA || defaultResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                runCatching { engine.setLanguage(Locale.US) }
            }
            runCatching { engine.setSpeechRate(speechRate) }
            engine.setOnUtteranceProgressListener(
                object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        synchronized(lock) {
                            if (!isShutDown && utteranceId == currentUtteranceId) {
                                notifySpeaking(true)
                            }
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        handleUtteranceEnd(utteranceId)
                    }

                    override fun onStop(utteranceId: String?, interrupted: Boolean) {
                        handleUtteranceEnd(utteranceId)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        handleUtteranceEnd(utteranceId)
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        handleUtteranceEnd(utteranceId)
                    }
                },
            )
            isReady = true
            speechToRun = pendingSpeech
            pendingSpeech = null
        }

        if (!speechToRun.isNullOrBlank()) {
            speakSanitized(speechToRun)
        }
    }

    private fun handleUtteranceEnd(utteranceId: String?) {
        synchronized(lock) {
            if (!isShutDown && utteranceId == currentUtteranceId) {
                currentUtteranceId = null
                notifySpeaking(false)
            }
        }
    }

    fun setSpeechRate(rate: Float) {
        val clamped = rate.coerceIn(0.7f, 1.6f)
        val engine: TextToSpeech?
        synchronized(lock) {
            speechRate = clamped
            engine = if (isReady && !isShutDown) tts else null
        }
        if (engine != null) {
            runCatching { engine.setSpeechRate(clamped) }
        }
    }

    fun speak(text: String) {
        val sanitized = KevSpeechSanitizer.sanitizeForSpeech(text)
        if (sanitized.isBlank()) {
            stopSpeaking()
            return
        }
        speakSanitized(sanitized)
    }

    private fun speakSanitized(sanitized: String) {
        val engine: TextToSpeech
        val utteranceId: String
        synchronized(lock) {
            if (isShutDown) return
            if (!isReady) {
                pendingSpeech = sanitized
                return
            }
            engine = tts ?: return
            utteranceId = "kev-utt-${utteranceCounter.incrementAndGet()}"
            currentUtteranceId = utteranceId
        }
        val result = runCatching {
            engine.speak(sanitized, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        }.getOrDefault(TextToSpeech.ERROR)
        if (result == TextToSpeech.ERROR) {
            synchronized(lock) {
                if (currentUtteranceId == utteranceId) {
                    currentUtteranceId = null
                    notifySpeaking(false)
                }
            }
        }
    }

    fun stopSpeaking() {
        val engine: TextToSpeech?
        synchronized(lock) {
            pendingSpeech = null
            currentUtteranceId = null
            engine = tts
        }
        runCatching { engine?.stop() }
        notifySpeaking(false)
    }

    fun shutdown() {
        val engine: TextToSpeech?
        synchronized(lock) {
            if (isShutDown) return
            isShutDown = true
            isReady = false
            pendingSpeech = null
            currentUtteranceId = null
            engine = tts
            tts = null
        }
        runCatching {
            engine?.stop()
            engine?.setOnUtteranceProgressListener(null)
            engine?.shutdown()
        }
        notifySpeaking(false)
    }

    private fun notifySpeaking(speaking: Boolean) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            onSpeakingChanged(speaking)
        } else {
            mainHandler.post { onSpeakingChanged(speaking) }
        }
    }
}
