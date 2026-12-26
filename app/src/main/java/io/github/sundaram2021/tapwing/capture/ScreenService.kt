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
import kotlin.math.max

data class LocalView(val sharing: Boolean = false, val paused: Boolean = false,
                     val thumbnail: Bitmap? = null, val version: Long = 0, val acquiredAt: Long = 0)

/** One projection per grant. Only immutable thumbnails and explicit snapshots reach the UI. */
class ScreenService : Service() {
    private val thread = HandlerThread("TapwingFrame", Process.THREAD_PRIORITY_BACKGROUND)
    private lateinit var worker: Handler
    private var projection: MediaProjection? = null
    private var screen: VirtualDisplay? = null
    private val main = Handler(Looper.getMainLooper())
    private var dpi = 0
    private var width = 0
    private var height = 0
    private var limit = 0
    @Volatile private var visible = true
    @Volatile private var reader: ImageReader? = null
    private var last = 0L
    private var staging: Bitmap? = null
    private val timings by lazy { LongArray(224) }
    private var samples = 0
    private val callbacks = object : MediaProjection.Callback() {
        override fun onStop() { finishCapture() }
        override fun onCapturedContentResize(width: Int, height: Int) {
            if (current === this@ScreenService && width > 0 && height > 0) resize(width, height)
        }
        override fun onCapturedContentVisibilityChanged(isVisible: Boolean) {
            if (current !== this@ScreenService || visible == isVisible) return
            visible = isVisible
            synchronized(lock) {
                val state = live.value
                live.value = state.copy(thumbnail = null, version = state.version + 1)
            }
        }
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
        if (intent?.action == PAUSE || intent?.action == RESUME) {
            if (projection == null) stopSelf() else pause(intent.action == PAUSE)
            return START_NOT_STICKY
        }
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
            dpi = metrics.densityDpi
            limit = Frames.budget(this).edge
            current = this
            live.value = LocalView(sharing = true, version = live.value.version + 1)
            resize(metrics.widthPixels, metrics.heightPixels)
            main.postDelayed({ finishCapture() }, 60_000)
        } catch (_: RuntimeException) {
            finishCapture()
        }
        return START_NOT_STICKY
    }

    private fun resize(w: Int, h: Int) {
        val scale = minOf(1f, limit.toFloat() / max(w, h))
        val x = max(2, (w * scale).toInt() / 2 * 2)
        val y = max(2, (h * scale).toInt() / 2 * 2)
        if (width == x && height == y) return
        width = x
        height = y
        configure(live.value.paused)
    }

    private fun pause(value: Boolean) {
        if (current !== this || value == live.value.paused) return
        configure(value)
        if (isSharing) getSystemService(NotificationManager::class.java).notify(42, notification())
    }

    private fun configure(paused: Boolean) {
        try {
            val previous = reader
            reader = null
            screen?.surface = null
            worker.post {
                previous?.close()
                staging?.recycle()
                staging = null
                last = 0L
            }
            synchronized(lock) {
                latest = null
                live.value = LocalView(true, paused, version = live.value.version + 1)
            }
            if (paused) return
            val source = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            reader = source
            source.setOnImageAvailableListener({ schedule(it) }, worker)
            val display = screen
            if (display == null) {
                screen = checkNotNull(projection?.createVirtualDisplay("Tapwing preview", width, height, dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, source.surface, null, worker))
            } else {
                display.resize(width, height, dpi)
                display.surface = source.surface
            }
        } catch (_: RuntimeException) {
            finishCapture()
        }
    }

    private var pending: ImageReader? = null
    private fun schedule(source: ImageReader) {
        if (reader !== source || pending === source) return
        pending = source
        worker.postDelayed({
            if (pending === source) pending = null
            if (reader === source) receive(source)
        }, (last + 280 - SystemClock.elapsedRealtime()).coerceAtLeast(0))
    }

    private fun receive(source: ImageReader) {
        try {
            source.acquireLatestImage()?.use { image ->
                if (!isSharing || !visible) return
                last = SystemClock.elapsedRealtime()
                if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
                    main.post { finishCapture() }
                    return
                }
                val plane = image.planes.first()
                val stride = plane.rowStride / plane.pixelStride
                val scratch = staging ?: Bitmap.createBitmap(stride, image.height, Bitmap.Config.ARGB_8888)
                    .also { staging = it }
                scratch.copyPixelsFromBuffer(plane.buffer)
                val ratio = minOf(1f, 256f / max(image.width, image.height))
                val thumb = Bitmap.createBitmap(max(1, (image.width * ratio).toInt()),
                    max(1, (image.height * ratio).toInt()), Bitmap.Config.RGB_565)
                val src = android.graphics.Rect(0, 0, image.width, image.height)
                android.graphics.Canvas(thumb).drawBitmap(scratch, src,
                    android.graphics.Rect(0, 0, thumb.width, thumb.height), null)
                synchronized(lock) {
                    val state = live.value
                    if (!state.sharing || !visible || reader !== source || state.paused) return
                    val target = latest ?: Bitmap.createBitmap(image.width, image.height, Bitmap.Config.RGB_565)
                        .also { latest = it }
                    android.graphics.Canvas(target).drawBitmap(scratch, src, src, null)
                    if (!thumb.sameAs(state.thumbnail)) {
                        live.value = state.copy(thumbnail = thumb, version = state.version + 1, acquiredAt = last)
                    }
                }
            }
        } catch (_: RuntimeException) {
            main.post { if (reader === source) finishCapture() }
        }
    }

    // Debug-only latency to the ImageView binding, not compositor or cloud latency.
    override fun dump(fd: java.io.FileDescriptor, writer: java.io.PrintWriter, args: Array<out String>) {
        if (samples == 0) return
        val times = timings.copyOf(samples).sortedArray()
        writer.println("Preview bind: n=$samples p50=${times[samples / 2]}ms p95=${times[samples * 95 / 100]}ms")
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
        val paused = live.value.paused
        val toggle = PendingIntent.getService(this, 3, Intent(this, ScreenService::class.java)
            .setAction(if (paused) RESUME else PAUSE), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, id).apply {
            if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
            .setContentTitle(if (paused) "Tapwing • Paused" else "Tapwing • Viewing locally")
            .setContentText(if (paused) "Resume before the minute ends." else "Tap to review the latest frame. Stops after 60 seconds.")
            .setSmallIcon(R.drawable.ic_tile).setOngoing(true).setContentIntent(preview)
            .addAction(Notification.Action.Builder(null, if (paused) "Resume" else "Pause", toggle).build())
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
        main.removeCallbacksAndMessages(null)
        val lastReader = reader
        reader = null
        worker.post {
            lastReader?.close()
            staging?.recycle()
        }
        thread.quitSafely()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        const val CHANNEL = "screen"
        const val PREVIEW = "io.github.sundaram2021.tapwing.REVIEW"
        private const val PAUSE = "pause"
        private const val RESUME = "resume"
        private val lock = Any()
        private var latest: Bitmap? = null
        @Volatile private var current: ScreenService? = null
        private val live by lazy { MutableStateFlow(LocalView()) }
        val active by lazy { live.asStateFlow() }
        val isSharing get() = current != null && live.value.sharing

        fun togglePause() { current?.pause(!live.value.paused) }

        fun previewBound(view: LocalView) {
            val service = current ?: return
            if (service.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0) return
            if (service.samples < service.timings.size) {
                service.timings[service.samples++] = SystemClock.elapsedRealtime() - view.acquiredAt
            }
        }

        private fun clear() = synchronized(lock) {
            current = null
            latest = null
            live.value = LocalView(version = live.value.version + 1)
        }

        fun snapshot(): Bitmap? = synchronized(lock) {
            latest?.copy(Bitmap.Config.RGB_565, false)
        }

        fun stop(context: Context) {
            if (current != null) clear()
            context.stopService(Intent(context, ScreenService::class.java))
        }
    }
}
