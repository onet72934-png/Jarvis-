package com.jarvis.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.util.Locale

/** MainActivity की लॉग-स्क्रीन तक संदेश पहुँचाने के लिए */
object JarvisLog {
    var listener: ((String) -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())
    fun add(msg: String) {
        main.post { listener?.invoke(msg) }
    }
}

/**
 * हमेशा चलने वाली सेवा: माइक से सुनती है, "जार्विस" सुनते ही कमांड पकड़ती है
 * और Commander को देती है।
 */
class JarvisService : Service(), TextToSpeech.OnInitListener {

    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var running = false
    private var pendingSpeech = 0
    private var awaitingUntil = 0L
    private lateinit var commander: Commander

    private val wakeWords = listOf("जार्विस", "जारविस", "जार्विश", "जारविश", "जर्विस", "जरवीस", "jarvis")

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        commander = Commander(this) { say(it) }
        tts = TextToSpeech(this, this)
        startAsForeground()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            JarvisLog.add("इस फ़ोन में स्पीच रिकग्निशन उपलब्ध नहीं है (Google ऐप चालू करें)")
            stopSelf()
            return START_NOT_STICKY
        }
        if (!running) {
            running = true
            JarvisLog.add("Jarvis सुन रहा है… बोलिए \"जार्विस, …\"")
            listen()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        main.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        tts?.shutdown()
        JarvisLog.add("Jarvis बंद")
        super.onDestroy()
    }

    // ---------------------------------------------------------------- नोटिफिकेशन

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("jarvis", "Jarvis", NotificationManager.IMPORTANCE_LOW)
        )
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n: Notification = NotificationCompat.Builder(this, "jarvis")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Jarvis चालू है")
            .setContentText("बोलिए: \"जार्विस, …\"")
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
        ServiceCompat.startForeground(this, 1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
    }

    // ---------------------------------------------------------------- बोलना (TTS)

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        val r = tts?.setLanguage(Locale("hi", "IN"))
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            tts?.setLanguage(Locale.getDefault())
        }
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) = finished()

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finished()

            private fun finished() {
                main.post {
                    pendingSpeech = (pendingSpeech - 1).coerceAtLeast(0)
                    if (pendingSpeech == 0) listen()
                }
            }
        })
        ttsReady = true
    }

    private fun say(msg: String) {
        JarvisLog.add("Jarvis: $msg")
        if (!ttsReady) return
        main.post {
            pendingSpeech++
            recognizer?.cancel() // अपनी ही आवाज़ न सुने
            tts?.speak(msg, TextToSpeech.QUEUE_ADD, null, "u${System.nanoTime()}")
        }
    }

    // ---------------------------------------------------------------- सुनना

    private fun listen() {
        if (!running || pendingSpeech > 0) return
        main.post {
            if (!running || pendingSpeech > 0) return@post
            recognizer?.destroy()
            recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(listener)
            }
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            }
            recognizer?.startListening(i)
        }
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
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (text != null) onHeard(text)
            main.postDelayed({ listen() }, 300)
        }

        override fun onError(error: Int) {
            if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                JarvisLog.add("माइक की अनुमति नहीं है")
                stopSelf()
                return
            }
            val delay = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 1500L else 300L
            main.postDelayed({ listen() }, delay)
        }
    }

    private fun onHeard(text: String) {
        val n = normalize(text)
        val wake = wakeWords.map { normalize(it) }.firstOrNull { n.contains(it) }
        when {
            wake != null -> {
                val cmd = n.substringAfter(wake).trim()
                if (cmd.isEmpty()) {
                    awaitingUntil = System.currentTimeMillis() + 15_000
                    say("जी, बोलिए")
                } else {
                    awaitingUntil = 0L
                    run(cmd)
                }
            }
            System.currentTimeMillis() < awaitingUntil -> {
                awaitingUntil = 0L
                run(n)
            }
        }
    }

    private fun run(cmd: String) {
        JarvisLog.add("आपने कहा: $cmd")
        try {
            commander.handle(cmd)
        } catch (e: Exception) {
            say("कुछ गड़बड़ हो गई")
        }
    }
}
