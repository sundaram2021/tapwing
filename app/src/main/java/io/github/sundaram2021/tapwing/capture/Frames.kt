package io.github.sundaram2021.tapwing.capture

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import io.github.sundaram2021.tapwing.core.FrameBudget
import io.github.sundaram2021.tapwing.core.Link
import java.io.ByteArrayOutputStream
import kotlin.math.max

object Frames {
    fun link(context: Context): Link {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return Link.OFFLINE
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return Link.OFFLINE
        return if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
            caps.linkUpstreamBandwidthKbps < 1500) Link.CONSTRAINED else Link.NORMAL
    }

    fun budget(context: Context): FrameBudget {
        val am = context.getSystemService(ActivityManager::class.java)
        return FrameBudget.forDevice(am.isLowRamDevice || am.memoryClass <= 128, link(context))
    }

    fun read(context: Context, uri: Uri): Bitmap {
        require(uri.scheme == "content")
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        val edge = budget(context).edge
        val longest = max(options.outHeight, options.outWidth)
        require(options.outWidth > 0 && options.outHeight > 0 && longest <= 32000)
        options.inJustDecodeBounds = false
        while (longest / options.inSampleSize.coerceAtLeast(1) > edge * 1.4) {
            options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
        }
        options.inPreferredConfig = Bitmap.Config.RGB_565
        return requireNotNull(context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) })
    }

    fun encode(bitmap: Bitmap, limit: FrameBudget): ByteArray {
        var edge = minOf(limit.edge, max(bitmap.width, bitmap.height))
        var quality = limit.quality
        repeat(6) {
            val ratio = edge.toFloat() / max(bitmap.width, bitmap.height)
            val tmp = Bitmap.createBitmap(max(1,(bitmap.width*ratio).toInt()), max(1,(bitmap.height*ratio).toInt()), Bitmap.Config.RGB_565)
            val bytes = ByteArrayOutputStream(limit.maxBytes)
            try {
                Canvas(tmp).drawBitmap(bitmap, null, Rect(0,0,tmp.width,tmp.height), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                check(tmp.compress(Bitmap.CompressFormat.JPEG, quality, bytes))
                if (bytes.size() <= limit.maxBytes) return bytes.toByteArray()
            } finally {
                tmp.recycle()
            }
            edge = edge * 4 / 5
            quality = max(38,quality - 7)
        }
        throw IllegalArgumentException("Image too complex")
    }
}
