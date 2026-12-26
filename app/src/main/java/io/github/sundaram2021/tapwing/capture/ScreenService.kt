package io.github.sundaram2021.tapwing.capture

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.util.DisplayMetrics
import android.view.WindowManager
import io.github.sundaram2021.tapwing.MainActivity
import io.github.sundaram2021.tapwing.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max

/** A single attended, local-only capture. Notification freezes the last frame before returning. */
class ScreenService : Service() {
    private val thread = HandlerThread("TapwingFrame", Process.THREAD_PRIORITY_BACKGROUND)
    private lateinit var worker: Handler
    private var projection: MediaProjection? = null
    private var screen: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var last = 0L
    private var staging: Bitmap? = null
    private val callbacks = object : MediaProjection.Callback() {
        override fun onStop() { finishCapture() }
    }
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) finishCapture()
        }
    }

    override fun onCreate() {
        super.onCreate()
        thread.start()
        worker = Handler(thread.looper)
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
    }

    override fun onBind(intent: Intent?) = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val grant = intent?.getParcelableExtra<Intent>("grant")
        if (grant == null || getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            finishCapture()
            return START_NOT_STICKY
        }
        if (projection != null) return START_NOT_STICKY
        try {
            val note = notification()
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(42, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            } else startForeground(42, note)
            val manager = getSystemService(MediaProjectionManager::class.java)
            val session = checkNotNull(manager.getMediaProjection(Activity.RESULT_OK, grant))
            projection = session
            session.registerCallback(callbacks, Handler(Looper.getMainLooper()))
            val wm = getSystemService(WindowManager::class.java)
            val metrics = DisplayMetrics()
            wm.defaultDisplay.getRealMetrics(metrics)
            val edge = Frames.budget(this).edge
            val scale = minOf(1f, edge.toFloat() / max(metrics.widthPixels, metrics.heightPixels))
            val width = max(2, (metrics.widthPixels * scale).toInt() / 2 * 2)
            val height = max(2, (metrics.heightPixels * scale).toInt() / 2 * 2)
            val capture = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            reader = capture
            synchronized(buffer) {
                buffer.set(null)
                running.value = true
            }
            capture.setOnImageAvailableListener({ source -> receive(source) }, worker)
            screen = session.createVirtualDisplay("Tapwing preview", width, height, metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, capture.surface, null, worker)
            worker.postDelayed({ finishCapture() }, 60_000)
        } catch (_: RuntimeException) {
            finishCapture()
        }
        return START_NOT_STICKY
    }

    private fun receive(source: ImageReader) {
        try {
            source.acquireLatestImage()?.use { image ->
                val now = SystemClock.elapsedRealtime()
                if (!running.value || now - last < 280) return
                last = now
                if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
                    finishCapture()
                    return
                }
                val plane = image.planes.first()
                val stride = plane.rowStride / plane.pixelStride
                val scratch = staging ?: Bitmap.createBitmap(stride, image.height, Bitmap.Config.ARGB_8888)
                    .also { staging = it }
                scratch.copyPixelsFromBuffer(plane.buffer)
                synchronized(buffer) {
                    if (!running.value) return
                    val target = buffer.get() ?: Bitmap.createBitmap(image.width, image.height, Bitmap.Config.RGB_565)
                        .also { buffer.set(it) }
                    android.graphics.Canvas(target).drawBitmap(scratch, 0f, 0f, null)
                }
            }
        } catch (_: RuntimeException) {
            finishCapture()
        }
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        val id = CHANNEL
        nm.createNotificationChannel(NotificationChannel(id, "Screen sharing", NotificationManager.IMPORTANCE_LOW))
        val preview = PendingIntent.getActivity(this, 1,
            Intent(this, MainActivity::class.java).setAction(PREVIEW).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 2, Intent(this, ScreenService::class.java).setAction("STOP"),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, id).apply {
            if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
            .setContentTitle("Tapwing • Screen sharing")
            .setContentText("Tap to review the latest frame. Stops after 60 seconds.")
            .setSmallIcon(R.drawable.ic_tile).setOngoing(true).setContentIntent(preview)
            .addAction(Notification.Action.Builder(null, "Review frame", preview).build())
            .addAction(Notification.Action.Builder(null, "Stop", stop).build()).build()
    }

    private fun finishCapture() {
        clear()
        stopSelf()
    }

    override fun onDestroy() {
        unregisterReceiver(screenOff)
        clear()
        projection?.unregisterCallback(callbacks)
        screen?.release()
        projection?.stop()
        worker.removeCallbacksAndMessages(null)
        worker.post {
            reader?.close()
            staging?.recycle()
        }
        thread.quitSafely()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        const val CHANNEL = "screen"
        const val PREVIEW = "io.github.sundaram2021.tapwing.REVIEW"
        private val buffer = AtomicReference<Bitmap?>()
        private val state = lazy { MutableStateFlow(false) }
        private val running by state
        val active by lazy { running.asStateFlow() }
        val isSharing: Boolean get() = state.isInitialized() && running.value
        private fun clear() = synchronized(buffer) {
            running.value = false
            buffer.getAndSet(null)?.recycle()
        }
        fun take(context: Context): Bitmap? {
            val image = synchronized(buffer) {
                running.value = false
                buffer.getAndSet(null)
            }
            context.stopService(Intent(context, ScreenService::class.java))
            return image
        }
        fun stop(context: Context) {
            clear()
            context.stopService(Intent(context, ScreenService::class.java))
        }
    }
}
