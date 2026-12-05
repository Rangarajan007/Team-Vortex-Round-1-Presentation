package com.webapp.edithai.clash.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.webapp.edithai.clash.core.Diagnostics
import com.webapp.edithai.clash.core.SpeechFailure
import com.webapp.edithai.clash.ui.ClashControllerActivity

/**
 * Foreground service (type: microphone) that keeps listening while Clash Royale is on screen.
 * Android only lets an app record in the background from a foreground service started while the app is visible,
 * so the setup screen starts this; the notification has a Stop button.
 */
class ClashVoiceService : Service() {

    private var engine: SpeechEngine? = null

    private val listener = object : SpeechListener {
        override fun onPartial(text: String) = ClashRuntime.onTranscript(text, false, null)
        override fun onFinal(text: String, confidence: Float?) = ClashRuntime.onTranscript(text, true, confidence)
        override fun onStatus(message: String) {
            Diagnostics.speechStatus = message
            ClashRuntime.postInfo(message)
        }
        override fun onFailure(failure: SpeechFailure, detail: String?) {
            Diagnostics.speechErrors++
            Diagnostics.speechStatus = failure.title
            ClashRuntime.onSpeechFailure(failure, detail)
        }
        override fun onFatal(failure: SpeechFailure, detail: String?) {
            Diagnostics.speechErrors += 3
            Diagnostics.speechStatus = failure.title
            // The offline engine failing is not the end: fall back to the phone's own recogniser once.
            if (engine is VoskSpeechEngine && !fellBack && failure != SpeechFailure.PERMISSION_DENIED) {
                fellBack = true
                ClashRuntime.postInfo("Offline voice failed (${failure.title}). Switching to the Android recogniser.")
                engine?.stop()
                engine = EngineFactory.platformFallback(this@ClashVoiceService, this).also {
                    Diagnostics.speechEngine = it.name; it.start()
                }
                return
            }
            ClashRuntime.onSpeechFailure(failure, detail)
            stopSelf()
        }
    }
    private var fellBack = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ClashRuntime.stopService = { stopSelf() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ClashRuntime.init(applicationContext)
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        // A microphone foreground service may only start once the mic permission is granted (Android 14 enforces it).
        if (!hasMicPermission(this)) {
            // Defensive only: the app never starts us without the permission (see start()).
            runCatching { startForegroundCompat(micType = false) }
            ClashRuntime.onSpeechFailure(SpeechFailure.PERMISSION_DENIED)
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundCompat(micType = true)
        if (engine == null) {
            val err = ClashRuntime.arm()
            if (err != null) {
                ClashRuntime.postInfo(err)
                stopSelf()
                return START_NOT_STICKY
            }
            fellBack = false
            val choice = EngineFactory.create(this, listener)
            engine = choice.engine
            Diagnostics.speechEngine = choice.engine.name
            Diagnostics.speechStatus = "starting"
            ClashRuntime.postInfo("Voice: ${choice.engine.name}")
            choice.note?.let { ClashRuntime.postInfo(it) }
            choice.engine.start()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        engine?.stop(); engine = null
        Diagnostics.speechEngine = ""
        ClashRuntime.stopService = null
        ClashRuntime.disarm()
        super.onDestroy()
    }

    private fun startForegroundCompat(micType: Boolean) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Voice controller", NotificationManager.IMPORTANCE_LOW)
                    .apply { description = "Shown while the Clash Royale voice controller is listening" },
            )
        }
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, ClashControllerActivity::class.java), flags)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ClashVoiceService::class.java).setAction(ACTION_STOP), flags,
        )
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Clash voice controller is listening")
            .setContentText("The microphone is on. Say \"stop listening\" or tap Stop to turn it off.")
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        val type = if (micType && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        ServiceCompat.startForeground(this, NOTIF_ID, n, type)
    }

    companion object {
        const val ACTION_STOP = "com.webapp.edithai.clash.STOP"
        private const val CHANNEL = "clash_voice"
        private const val NOTIF_ID = 4107

        /** Returns false (and starts nothing) when the microphone permission has not been granted yet. */
        fun start(context: Context): Boolean {
            if (!hasMicPermission(context)) return false
            androidx.core.content.ContextCompat.startForegroundService(context, Intent(context, ClashVoiceService::class.java))
            return true
        }

        fun stop(context: Context) {
            context.startService(Intent(context, ClashVoiceService::class.java).setAction(ACTION_STOP))
        }
    }
}
