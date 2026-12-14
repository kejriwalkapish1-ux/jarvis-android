package com.kapish.jarvis

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.SweepGradient
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.math.min
import kotlin.math.sin

class JarvisService : Service(), TextToSpeech.OnInitListener {
    private val h = Handler(Looper.getMainLooper())
    private var sr: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speaking = false
    private var active = false
    private var running = true
    private var overlay: Overlay? = null
    private var doneCb: (() -> Unit)? = null
    private lateinit var wm: WindowManager
    private val wake = Regex("\\b(jarvis|jarvas|jervis|travis|jarvice)\\b", RegexOption.IGNORE_CASE)
    private val idle = Runnable { if (speaking) armIdle() else deactivate() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("jarvis", "Jarvis listening", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "jarvis")
            .setContentTitle("Jarvis is listening")
            .setContentText("Say \"Jarvis\"")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(1, n)
        tts = TextToSpeech(this, this)
        listen()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("en", "IN")
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { finishSpeaking() }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) { finishSpeaking() }
            })
            ttsReady = true
        }
    }

    private fun finishSpeaking() {
        h.post {
            speaking = false
            overlay?.setTalking(false)
            val cb = doneCb
            doneCb = null
            cb?.invoke()
            if (active) armIdle()
            listen()
        }
    }

    private fun speak(text: String, after: (() -> Unit)? = null) {
        overlay?.setReply(text)
        if (!ttsReady) {
            h.postDelayed({ after?.invoke(); if (active) armIdle(); listen() }, 1500)
            return
        }
        speaking = true
        overlay?.setTalking(true)
        sr?.cancel()
        doneCb = after
        tts?.speak(text.take(400), TextToSpeech.QUEUE_FLUSH, null, "u")
    }

    private fun activate() {
        if (active) return
        active = true
        try {
            val o = Overlay(this)
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.BOTTOM
            o.setOnClickListener { deactivate() }
            wm.addView(o, lp)
            overlay = o
        } catch (e: Exception) {
            overlay = null
        }
        armIdle()
    }

    private fun deactivate() {
        active = false
        h.removeCallbacks(idle)
        overlay?.let { try { wm.removeView(it) } catch (e: Exception) {} }
        overlay = null
    }

    private fun armIdle() {
        h.removeCallbacks(idle)
        h.postDelayed(idle, 9000)
    }

    private fun listen() {
        if (!running || speaking) return
        h.post {
            if (!running || speaking) return@post
            if (!SpeechRecognizer.isRecognitionAvailable(this)) return@post
            sr?.destroy()
            val r = SpeechRecognizer.createSpeechRecognizer(this)
            sr = r
            r.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
                override fun onPartialResults(partialResults: Bundle?) {
                    val t = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: return
                    if (!active && wake.containsMatchIn(t)) activate()
                    if (active) { overlay?.setHeard(t); armIdle() }
                }
                override fun onResults(results: Bundle?) {
                    val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (t != null) process(t)
                    if (!speaking) h.postDelayed({ listen() }, 150)
                }
                override fun onError(error: Int) {
                    if (speaking) return
                    val delay = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 1000L else 250L
                    h.postDelayed({ listen() }, delay)
                }
            })
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            try { r.startListening(i) } catch (e: Exception) {}
        }
    }

    private fun process(text: String) {
        val m = wake.find(text)
        if (!active && m == null) return
        if (!active) activate()
        overlay?.setHeard(text)
        armIdle()
        val cmd = if (m != null) text.substring(m.range.last + 1).trim(' ', ',', '.', '!', '?') else text.trim()
        if (cmd.isEmpty()) { speak("Yes?"); return }
        if (Regex("^(bye|goodbye|stop|cancel|never mind|that's all|thanks?|thank you)\\b", RegexOption.IGNORE_CASE).containsMatchIn(cmd)) {
            speak("Anytime.") { deactivate() }
            return
        }
        Commands.run(this, cmd) { reply -> h.post { speak(reply) } }
    }

    override fun onDestroy() {
        running = false
        h.removeCallbacksAndMessages(null)
        deactivate()
        sr?.destroy()
        tts?.shutdown()
        super.onDestroy()
    }

    private class Orb(c: Context) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private var t = 0f
        var talking = false
        private val anim = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 3000
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { t = it.animatedValue as Float; invalidate() }
        }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); anim.start() }
        override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val base = min(width, height) / 2f * 0.6f
            val speed = if (talking) 6.0 else 2.0
            val amp = if (talking) 0.14f else 0.05f
            val r = base * (1f + amp * sin(Math.toRadians(t * speed)).toFloat())
            p.shader = null
            p.color = 0x3338D6FF
            canvas.drawCircle(cx, cy, r * 1.3f, p)
            p.shader = SweepGradient(cx, cy, intArrayOf(0xFF38D6FF.toInt(), 0xFF7B5CFF.toInt(), 0xFFFF4FD8.toInt(), 0xFF38D6FF.toInt()), null)
            canvas.save()
            canvas.rotate(t, cx, cy)
            canvas.drawCircle(cx, cy, r, p)
            canvas.restore()
        }
    }

    private class Overlay(c: Context) : LinearLayout(c) {
        private val orb = Orb(c)
        private val heard = TextView(c)
        private val reply = TextView(c)

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val dp = { v: Int -> TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt() }
            setPadding(dp(20), dp(16), dp(20), dp(28))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F2010812"))
                cornerRadii = floatArrayOf(dp(28).toFloat(), dp(28).toFloat(), dp(28).toFloat(), dp(28).toFloat(), 0f, 0f, 0f, 0f)
            }
            addView(orb, LayoutParams(dp(190), dp(190)))
            heard.apply { setTextColor(Color.WHITE); textSize = 16f; gravity = Gravity.CENTER; text = "Listening..." }
            reply.apply { setTextColor(Color.parseColor("#8eefff")); textSize = 18f; gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) }
            addView(heard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            addView(reply, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }

        fun setHeard(t: String) { heard.text = t }
        fun setReply(t: String) { reply.text = t }
        fun setTalking(b: Boolean) { orb.talking = b }
    }
}
