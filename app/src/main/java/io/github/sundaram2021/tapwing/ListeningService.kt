package io.github.sundaram2021.tapwing

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.*

/** A visible, session-scoped microphone lease. Never restored after process death. */
class ListeningService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var owner: ResultReceiver? = null
    private val monitor = object : Runnable {
        override fun run() {
            if (available(this@ListeningService)) handler.postDelayed(this, 2000)
            else finish()
        }
    }

    override fun onBind(intent: Intent?) = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            finish()
            return START_NOT_STICKY
        }
        val receiver = intent?.getParcelableExtra<ResultReceiver>(CALLBACK)
        if (receiver == null || owner != null) {
            receiver?.send(ENDED,null)
            if (owner == null) stopSelf()
            return START_NOT_STICKY
        }
        owner = receiver
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL,"Hands-free",NotificationManager.IMPORTANCE_LOW))
            check(available(this))
            val stop = PendingIntent.getService(this,0,Intent(this,ListeningService::class.java).setAction(STOP),
                PendingIntent.FLAG_IMMUTABLE)
            val open = PendingIntent.getActivity(this,0,Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE)
            val notification = Notification.Builder(this,CHANNEL)
                .setSmallIcon(R.drawable.ic_voice).setOngoing(true).setContentIntent(open)
                .setContentTitle("Tapwing • Hands-free active")
                .setContentText("Microphone enabled between tasks. Tap to return.")
                .setDeleteIntent(stop)
                .addAction(Notification.Action.Builder(null,"Stop",stop).build())
                .apply {
                    if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                }.build()
            if (Build.VERSION.SDK_INT >= 30) startForeground(43,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            else startForeground(43,notification)
            receiver.send(STARTED,null)
            handler.post(monitor)
        } catch (_: RuntimeException) {
            finish()
        }
        return START_NOT_STICKY
    }

    private fun finish() {
        handler.removeCallbacks(monitor)
        owner?.send(ENDED,null)
        owner = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(monitor)
        owner?.send(ENDED,null)
        owner = null
        super.onDestroy()
    }

    companion object {
        const val CALLBACK = "callback"
        const val STARTED = 1
        const val ENDED = 2
        private const val CHANNEL = "listening"
        private const val STOP = "stop"
        fun available(context: Context): Boolean {
            val notifications = context.getSystemService(NotificationManager::class.java)
            return context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
                notifications.areNotificationsEnabled() &&
                notifications.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE &&
                !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked &&
                context.getSystemService(PowerManager::class.java).isInteractive
        }
    }
}
