package com.edgedeck.app.feature.live

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the UI says about speech output. Facts come from the TextToSpeech API, nothing assumed. */
sealed interface TtsInfo {
    data object Initializing : TtsInfo
    data class Ready(
        val engineLabel: String,
        val enginePackage: String,
        val voiceName: String?,
        val voiceLocale: String?,
        /** Voice.isNetworkConnectionRequired; null = the engine reported no voice. */
        val networkRequired: Boolean?,
        /** True when an installed offline voice was picked by EdgeDeck. */
        val offlineVoicePicked: Boolean,
    ) : TtsInfo
    data class Unavailable(val reason: String) : TtsInfo

    companion object {
        /**
         * The engine's default voice is used only if it reports isNetworkConnectionRequired == false; otherwise speech
         * is off, so reply text is never handed to a voice that may synthesize it online.
         */
        fun offlineOnly(engineLabel: String, enginePackage: String, voiceName: String?, voiceLocale: String?, networkRequired: Boolean?): TtsInfo =
            if (networkRequired == false) {
                Ready(engineLabel, enginePackage, voiceName, voiceLocale, false, offlineVoicePicked = false)
            } else {
                Unavailable(
                    "No offline voice is installed for this language in $engineLabel" +
                        (if (networkRequired == true) " (its default voice needs the network)" else " (it doesn't say whether its voice is offline)") +
                        ", so spoken replies are off and reply text stays on the phone. Install an offline voice in " +
                        "Android Settings → Text-to-speech output, then reopen Live mode. Replies are shown as text.",
                )
            }
    }
}

/**
 * [LiveSpeaker] over [TextToSpeech] (QUEUE_ADD per sentence). Uses only voices with
 * isNetworkConnectionRequired == false: an installed offline voice, else the default voice if it is offline.
 * Without one, speech is off and replies are text only, so reply text never goes to an online voice.
 */
class AndroidTtsSpeaker(context: Context) : LiveSpeaker {
    private val lock = Any()
    private val _speaking = MutableStateFlow(false)
    override val speaking: StateFlow<Boolean> = _speaking.asStateFlow()
    private val _info = MutableStateFlow<TtsInfo>(TtsInfo.Initializing)
    val info: StateFlow<TtsInfo> = _info.asStateFlow()

    private var ready = false
    private var shutdown = false
    private var epoch = 0
    private var seq = 0
    private var outstanding = 0
    private val beforeReady = ArrayList<String>()

    private fun onInit(status: Int) {
        synchronized(lock) {
            if (shutdown) return
            if (status != TextToSpeech.SUCCESS) {
                _info.value = TtsInfo.Unavailable("TextToSpeech failed to initialize (status $status). Replies are shown as text only.")
                beforeReady.clear()
                outstanding = 0
                _speaking.value = false
                return
            }
            tts.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            tts.setOnUtteranceProgressListener(listener)
            _info.value = configureVoice()
            ready = true
            val queued = beforeReady.toList()
            beforeReady.clear()
            queued.forEach { enqueue(it) }
        }
    }

    private fun configureVoice(): TtsInfo {
        val enginePackage = tts.defaultEngine.orEmpty()
        val engineLabel = runCatching { tts.engines.firstOrNull { it.name == enginePackage }?.label }.getOrNull()
            ?: enginePackage.ifEmpty { "Unknown engine" }
        val locale = Locale.getDefault()
        val voices: Set<Voice> = runCatching { tts.voices }.getOrNull().orEmpty()
        val candidates = voices.map {
            VoiceCandidate(
                name = it.name,
                locale = it.locale,
                networkRequired = it.isNetworkConnectionRequired,
                notInstalled = it.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true,
                quality = it.quality,
            )
        }
        val picked = pickOfflineVoice(candidates, locale)?.let { c -> voices.firstOrNull { it.name == c.name } }
        if (picked != null && tts.setVoice(picked) == TextToSpeech.SUCCESS) {
            return TtsInfo.Ready(engineLabel, enginePackage, picked.name, picked.locale.toLanguageTag(), picked.isNetworkConnectionRequired, true)
        }
        runCatching { tts.setLanguage(locale) }
        val current = runCatching { tts.voice }.getOrNull()
        // Only speak with a voice that reports it works offline: an online (or unknown) voice would send reply
        // text to the TTS engine's servers, and Live mode promises nothing leaves the phone (code scanning alert #3,
        // CWE-359).
        return TtsInfo.offlineOnly(engineLabel, enginePackage, current?.name, current?.locale?.toLanguageTag(), current?.isNetworkConnectionRequired)
    }

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = Unit
        override fun onDone(utteranceId: String?) = finished(utteranceId)
        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) = finished(utteranceId)
        override fun onError(utteranceId: String?, errorCode: Int) = finished(utteranceId)
        override fun onStop(utteranceId: String?, interrupted: Boolean) = finished(utteranceId)
    }

    // Declared after everything onInit touches, in case an engine calls back during construction.
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status -> onInit(status) }

    private fun finished(utteranceId: String?) {
        synchronized(lock) {
            if (utteranceId?.substringBefore(':') != "live$epoch") return // from before a stop()
            outstanding = (outstanding - 1).coerceAtLeast(0)
            if (outstanding == 0) _speaking.value = false
        }
    }

    override fun speak(text: String) {
        if (text.isBlank()) return
        synchronized(lock) {
            if (shutdown || _info.value is TtsInfo.Unavailable) return
            outstanding++
            _speaking.value = true
            if (ready) enqueue(text) else beforeReady += text
        }
    }

    private fun enqueue(text: String) {
        val id = "live$epoch:${seq++}"
        val result = tts.speak(text, TextToSpeech.QUEUE_ADD, null, id)
        if (result != TextToSpeech.SUCCESS) finished(id)
    }

    override fun stop() {
        synchronized(lock) {
            epoch++
            outstanding = 0
            beforeReady.clear()
            _speaking.value = false
            if (ready) runCatching { tts.stop() }
        }
    }

    fun shutdown() {
        synchronized(lock) {
            stop()
            shutdown = true
            runCatching { tts.shutdown() }
        }
    }
}
