package io.github.sundaram2021.tapwing

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.CalendarContract
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import io.github.sundaram2021.tapwing.capture.Frames
import io.github.sundaram2021.tapwing.core.Poster
import java.io.File
import java.time.ZoneId

object PosterFiles {
    fun read(context: Context, uri: Uri): Bitmap {
        require(uri.scheme == "content")
        if (Build.VERSION.SDK_INT < 28) {
            val image = Frames.read(context, uri)
            val orientation = try {
                context.contentResolver.openInputStream(uri)?.use {
                    ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_NORMAL)
                }
            } catch (_: java.io.IOException) { return image }
            val transform = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> transform.setScale(-1f,1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> transform.setScale(1f,-1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> transform.setRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_90 -> transform.setRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_270 -> transform.setRotate(-90f)
                ExifInterface.ORIENTATION_TRANSPOSE, ExifInterface.ORIENTATION_TRANSVERSE -> {
                    transform.setScale(-1f,1f)
                    transform.postRotate(if (orientation == ExifInterface.ORIENTATION_TRANSPOSE) -90f else 90f)
                }
                else -> return image
            }
            return Bitmap.createBitmap(image,0,0,image.width,image.height,transform,true)
        }
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val longest = maxOf(info.size.width, info.size.height)
            require(longest in 1..32000)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSampleSize((longest + 1439) / 1440)
        }
    }

    fun render(poster: Poster, photo: Bitmap?, width: Int): Bitmap {
        val output = Bitmap.createBitmap(width, width * 4 / 3, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        canvas.scale(width / 1080f, width / 1080f)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (photo != null) {
            val scale = maxOf(1080f / photo.width, 1440f / photo.height)
            val x = (1080 - photo.width * scale) / 2
            val y = (1440 - photo.height * scale) / 2
            canvas.drawBitmap(photo, null, RectF(x,y,1080-x,1440-y), paint)
        } else {
            paint.shader = LinearGradient(0f,0f,1080f,1440f,0xff153786.toInt(),0xff45bca7.toInt(),Shader.TileMode.CLAMP)
            canvas.drawPaint(paint)
        }
        paint.shader = LinearGradient(0f,0f,0f,1440f,
            intArrayOf(0xb0000018.toInt(),0x20000000,0x10000000,0xe0000014.toInt()),
            floatArrayOf(0f,0.45f,0.65f,1f), Shader.TileMode.CLAMP)
        canvas.drawPaint(paint)
        paint.shader = null
        paint.setShadowLayer(6f,0f,2f,Color.BLACK)
        fun block(text: String, size: Int, height: Int, bottom: Boolean) {
            paint.textSize = size.toFloat()
            var layout: StaticLayout
            while (true) {
                layout = StaticLayout.Builder.obtain(text,0,text.length,paint,944).build()
                if (layout.height <= height || paint.textSize <= 24) break
                paint.textSize -= 4
            }
            canvas.save()
            canvas.translate(68f, if (bottom) 1372f - layout.height else 68f)
            layout.draw(canvas)
            canvas.restore()
        }
        paint.color = Color.BLACK or poster.ink.rgb
        paint.typeface = Typeface.create(listOf("sans-serif-condensed","serif","monospace")[poster.font],Typeface.BOLD)
        block(poster.title,poster.size,860,false)
        paint.color = Color.WHITE
        paint.typeface = Typeface.DEFAULT_BOLD
        block(listOf(poster.details,poster.location).filter { it.isNotBlank() }.joinToString("\n"),48,380,true)
        return output
    }

    fun event(poster: Poster, zone: ZoneId): Intent? {
        val start = poster.start(zone) ?: return null
        return Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
            // Keep a crashing editor out of the poster's back stack.
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(CalendarContract.Events.TITLE,poster.title)
            .putExtra(CalendarContract.Events.EVENT_LOCATION,poster.location)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME,start)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME,start + 3600000L)
    }

    fun encode(poster: Poster, photo: Bitmap?, stream: java.io.OutputStream) {
        val image = render(poster, photo, 1080)
        try {
            check(image.compress(Bitmap.CompressFormat.JPEG,92,stream))
        } finally { image.recycle() }
    }

    fun share(context: Context, poster: Poster, photo: Bitmap?, caption: String): Intent {
        val dir = File(context.cacheDir,"posters")
        dir.mkdirs()
        dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000 }?.forEach { it.delete() }
        val file = File.createTempFile("poster-", ".jpg", dir)
        try {
            file.outputStream().use { encode(poster,photo,it) }
            val image = FileProvider.getUriForFile(context,context.packageName + ".posters",file)
            return Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, image)
                if (caption.isNotBlank()) putExtra(Intent.EXTRA_TEXT,caption)
                clipData = ClipData.newRawUri("Poster",image)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    }
}
