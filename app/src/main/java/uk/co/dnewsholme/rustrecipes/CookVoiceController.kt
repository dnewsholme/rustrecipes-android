package uk.co.dnewsholme.rustrecipes

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale

/**
 * Main-thread controller wrapping Android's native SpeechRecognizer and TextToSpeech
 * for hands-free Cook Mode navigation and step read-aloud.
 */
class CookVoiceController(
    private val context: Context,
    private val onCommand: (VoiceCommandParser.VoiceCommand, String) -> Unit,
    private val onListeningChanged: (Boolean, String?) -> Unit
) : TextToSpeech.OnInitListener {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingUtterance: String? = null
    private var listeningDesired = false
    private var isSpeaking = false
    private var restartRunnable: Runnable? = null

    fun isAvailable(): Boolean = try {
        SpeechRecognizer.isRecognitionAvailable(context)
    } catch (_: Exception) {
        false
    }

    fun startListening(): Boolean {
        if (!isAvailable()) {
            onListeningChanged(false, "Speech recognition is unavailable on this device.")
            return false
        }
        listeningDesired = true
        mainHandler.post {
            if (!listeningDesired || isSpeaking) return@post
            startRecognizerInternal()
        }
        onListeningChanged(true, null)
        return true
    }

    fun stopListening() {
        listeningDesired = false
        cancelPendingRestart()
        mainHandler.post {
            try {
                speechRecognizer?.stopListening()
                speechRecognizer?.cancel()
            } catch (_: Exception) {
            }
        }
        onListeningChanged(false, null)
    }

    fun speak(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        mainHandler.post {
            if (tts == null) {
                pendingUtterance = clean
                tts = TextToSpeech(context.applicationContext, this)
                return@post
            }
            if (!ttsReady) {
                pendingUtterance = clean
                return@post
            }
            speakInternal(clean)
        }
    }

    fun stopSpeaking() {
        pendingUtterance = null
        mainHandler.post {
            try {
                tts?.stop()
            } catch (_: Exception) {
            }
            isSpeaking = false
        }
    }

    fun destroy() {
        listeningDesired = false
        cancelPendingRestart()
        mainHandler.post {
            try {
                speechRecognizer?.destroy()
            } catch (_: Exception) {
            }
            speechRecognizer = null
            try {
                tts?.stop()
                tts?.shutdown()
            } catch (_: Exception) {
            }
            tts = null
            ttsReady = false
            isSpeaking = false
        }
    }

    override fun onInit(status: Int) {
        mainHandler.post {
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.getDefault()
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        isSpeaking = true
                        mainHandler.post {
                            cancelPendingRestart()
                            try {
                                speechRecognizer?.cancel()
                            } catch (_: Exception) {
                            }
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        isSpeaking = false
                        if (listeningDesired) {
                            scheduleRestart(350L)
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        isSpeaking = false
                        if (listeningDesired) {
                            scheduleRestart(500L)
                        }
                    }
                })
                ttsReady = true
                val pending = pendingUtterance
                pendingUtterance = null
                if (!pending.isNullOrBlank()) {
                    speakInternal(pending)
                }
            } else {
                Log.w("RustRecipesVoice", "TextToSpeech init failed with status=$status")
                ttsReady = false
                pendingUtterance = null
            }
        }
    }

    private fun speakInternal(text: String) {
        isSpeaking = true
        cancelPendingRestart()
        try {
            speechRecognizer?.cancel()
        } catch (_: Exception) {
        }
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "rr_cook_step_${System.currentTimeMillis()}")
    }

    private fun ensureRecognizer(): SpeechRecognizer? {
        if (speechRecognizer != null) return speechRecognizer
        return try {
            SpeechRecognizer.createSpeechRecognizer(context).also { sr ->
                sr.setRecognitionListener(listener)
                speechRecognizer = sr
            }
        } catch (e: Exception) {
            Log.e("RustRecipesVoice", "Failed to create SpeechRecognizer", e)
            null
        }
    }

    private fun startRecognizerInternal() {
        val sr = ensureRecognizer() ?: run {
            listeningDesired = false
            onListeningChanged(false, "Unable to start speech recognition.")
            return
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }
        try {
            sr.startListening(intent)
        } catch (e: Exception) {
            Log.w("RustRecipesVoice", "startListening failed", e)
            if (listeningDesired) {
                scheduleRestart(800L)
            }
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        cancelPendingRestart()
        if (!listeningDesired || isSpeaking) return
        val runnable = Runnable {
            if (listeningDesired && !isSpeaking) {
                startRecognizerInternal()
            }
        }
        restartRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    private fun cancelPendingRestart() {
        restartRunnable?.let { mainHandler.removeCallbacks(it) }
        restartRunnable = null
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onPartialResults(partialResults: Bundle?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onResults(results: Bundle?) {
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            var handled = false
            for (transcript in matches) {
                val cmd = VoiceCommandParser.parse(transcript)
                if (cmd !is VoiceCommandParser.VoiceCommand.None) {
                    onCommand(cmd, transcript)
                    handled = true
                    break
                }
            }
            if (!handled && matches.isNotEmpty() && BuildConfig.DEBUG) {
                Log.d("RustRecipesVoice", "Unmatched speech: ${matches.first()}")
            }
            if (listeningDesired && !isSpeaking) {
                scheduleRestart(350L)
            }
        }

        override fun onError(error: Int) {
            when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    listeningDesired = false
                    onListeningChanged(false, "Microphone permission is required for voice commands.")
                }
                SpeechRecognizer.ERROR_AUDIO -> {
                    listeningDesired = false
                    onListeningChanged(false, "Audio recording error.")
                }
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                    if (listeningDesired && !isSpeaking) {
                        scheduleRestart(500L)
                    }
                }
                else -> {
                    if (listeningDesired && !isSpeaking) {
                        scheduleRestart(900L)
                    }
                }
            }
        }
    }
}
