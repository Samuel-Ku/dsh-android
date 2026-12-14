package com.dshandroid.app.ui.chat

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.dshandroid.app.data.chunkForSpeech
import java.util.Locale

/** Why the last read-aloud request did not speak; the UI maps these to strings. */
enum class ReadAloudHint { UNAVAILABLE, NO_VOICE, EMPTY, FAILED }

/**
 * On-device read-aloud over [TextToSpeech] (#19). Explicit tap only, no host call,
 * no autoplay. Owned by ChatScreen via `remember`; the screen stops it on session
 * switch and on backgrounding, and shuts it down when the chat leaves composition.
 *
 * [speakingMessageKey] identifies the message currently being spoken (the chat
 * row's seq as a string) so only that row shows the stop affordance. It clears
 * when the last queued utterance finishes or errors.
 */
class ReadAloudController(context: Context) {

  var speakingMessageKey: String? by mutableStateOf(null)
    private set
  var hint: ReadAloudHint? by mutableStateOf(null)
    private set

  private val appContext: Context = context.applicationContext
  private var tts: TextToSpeech? = null
  private var ready = false
  private var initFailed = false
  private var voiceAvailable = true
  private var pending: Pair<String, List<String>>? = null
  private var lastUtteranceId: String? = null
  private var utteranceCounter = 0

  init {
    val engine = TextToSpeech(appContext) { status ->
      if (status == TextToSpeech.SUCCESS) {
        resolveLanguage()
        ready = true
        val queued = pending
        pending = null
        if (queued != null) play(queued.first, queued.second)
      } else {
        initFailed = true
        pending = null
        speakingMessageKey = null
        hint = ReadAloudHint.UNAVAILABLE
      }
    }
    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
      override fun onStart(utteranceId: String?) = Unit

      override fun onDone(utteranceId: String?) {
        if (utteranceId != null && utteranceId == lastUtteranceId) {
          speakingMessageKey = null
          lastUtteranceId = null
        }
      }

      override fun onError(utteranceId: String?) = onUtteranceError(utteranceId)

      override fun onError(utteranceId: String?, errorCode: Int) = onUtteranceError(utteranceId)
    })
    tts = engine
  }

  /** Speaks [text] for message [key], replacing anything currently spoken. */
  fun speak(key: String, text: String) {
    val chunks = chunkForSpeech(text)
    if (chunks.isEmpty()) {
      hint = ReadAloudHint.EMPTY
      return
    }
    if (initFailed || tts == null) {
      hint = ReadAloudHint.UNAVAILABLE
      return
    }
    if (!ready) {
      // Engine still initialising: speak once it reports ready (stop() cancels this).
      pending = key to chunks
      speakingMessageKey = key
      hint = null
      return
    }
    if (!voiceAvailable) {
      hint = ReadAloudHint.NO_VOICE
      speakingMessageKey = null
      return
    }
    play(key, chunks)
  }

  /** Stops speech and drops any not-yet-started request. Keeps the current hint. */
  fun stop() {
    pending = null
    speakingMessageKey = null
    lastUtteranceId = null
    tts?.stop()
  }

  /** Stops speech and releases the engine. The controller must not be reused after this. */
  fun shutdown() {
    stop()
    tts?.shutdown()
    tts = null
    ready = false
  }

  private fun resolveLanguage() {
    val engine = tts ?: return
    val result = engine.setLanguage(Locale.getDefault())
    // setLanguage returns a non-negative availability level, or LANG_MISSING_DATA /
    // LANG_NOT_SUPPORTED (both negative) when no voice covers the default locale.
    voiceAvailable = result >= 0 && !engine.voices.isNullOrEmpty()
    if (!voiceAvailable) hint = ReadAloudHint.NO_VOICE
  }

  private fun play(key: String, chunks: List<String>) {
    val engine = tts ?: return
    if (initFailed) {
      hint = ReadAloudHint.UNAVAILABLE
      speakingMessageKey = null
      return
    }
    if (!voiceAvailable) {
      hint = ReadAloudHint.NO_VOICE
      speakingMessageKey = null
      return
    }
    val batch = ++utteranceCounter
    val ids = chunks.indices.map { index -> "dsh-read-aloud-$batch-$index" }
    lastUtteranceId = ids.lastOrNull()
    speakingMessageKey = key
    hint = null
    var started = false
    chunks.forEachIndexed { index, chunk ->
      val params = Bundle().apply {
        putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, ids[index])
      }
      val mode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
      val result = engine.speak(chunk, mode, params, ids[index])
      if (result == TextToSpeech.SUCCESS) {
        started = true
      } else if (index == 0) {
        // Nothing queued behind a failed flush; later chunks would queue onto silence.
        speakingMessageKey = null
        lastUtteranceId = null
        hint = ReadAloudHint.FAILED
        return
      }
    }
    if (!started) {
      speakingMessageKey = null
      lastUtteranceId = null
      hint = ReadAloudHint.FAILED
    }
  }

  private fun onUtteranceError(utteranceId: String?) {
    if (utteranceId == null || utteranceId != lastUtteranceId) return
    val wasSpeaking = speakingMessageKey != null
    speakingMessageKey = null
    lastUtteranceId = null
    // A user/session stop clears state first, so landing here while speaking is a real failure.
    if (wasSpeaking) hint = ReadAloudHint.FAILED
  }
}
