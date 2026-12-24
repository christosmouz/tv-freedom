package org.tvfreedom.phone.web

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Reads aloud with the phone's own voice, as a browser does for a page. Starts the first time it is needed. */
class Reader(private val context: Context) {
    private var voice: TextToSpeech? = null
    private var ready = false
    private var next: Pair<String, String>? = null

    fun say(words: String, language: String) {
        next = words to language
        if (voice == null) voice = TextToSpeech(context.applicationContext) { ready = it == TextToSpeech.SUCCESS; speak() }
        speak()
    }

    private fun speak() {
        val (words, language) = next?.takeIf { ready } ?: return
        next = null
        val tts = voice ?: return
        tts.language = if (language.isEmpty()) Locale.getDefault() else Locale.forLanguageTag(language)
        words.chunked(TextToSpeech.getMaxSpeechInputLength()).forEachIndexed { i, part ->
            tts.speak(part, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "reply$i")
        }
    }

    fun hush() { next = null; voice?.stop() }

    fun close() { voice?.shutdown(); voice = null; ready = false }
}
