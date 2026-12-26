package io.github.sundaram2021.tapwing

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.provider.CalendarContract
import io.github.sundaram2021.tapwing.core.Poster
import java.io.File
import java.time.ZoneId

fun checkPosterFiles(context: Context, results: Bundle, preview: Boolean) {
    val poster = Poster("Morning Walk", "2028-02-15 07:30", "City Park", ink = Poster.Ink.YELLOW)
    val photo = Bitmap.createBitmap(360,640,Bitmap.Config.RGB_565)
    photo.eraseColor(Color.rgb(32,85,138))
    val share = PosterFiles.share(context,poster,photo,poster.caption())
    check(share.action == Intent.ACTION_SEND && share.type == "image/jpeg")
    check(share.flags == Intent.FLAG_GRANT_READ_URI_PERMISSION)
    check(share.getStringExtra(Intent.EXTRA_TEXT) == poster.caption())
    val uri = checkNotNull(share.clipData?.getItemAt(0)?.uri)
    check(uri.scheme == "content" && uri.authority == context.packageName + ".posters")
    @Suppress("DEPRECATION")
    check(share.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM) == uri)
    val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
    val decoded = BitmapFactory.decodeByteArray(bytes,0,bytes.size)
    check(decoded.width == 1080 && decoded.height == 1440)
    check(Color.blue(decoded.getPixel(540,720)) > Color.red(decoded.getPixel(540,720)))
    check(PosterFiles.read(context,uri).width in 1..1440)
    if (preview) File(context.filesDir,"synthetic-poster.jpg").writeBytes(bytes)
    context.contentResolver.delete(uri,null,null)
    results.putInt("poster_jpeg_bytes",bytes.size)
    results.putString("poster_share","PASS")
    val zone = ZoneId.systemDefault()
    val event = checkNotNull(PosterFiles.event(poster,zone))
    check(event.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    check(event.action == Intent.ACTION_INSERT && event.data == CalendarContract.Events.CONTENT_URI)
    check(event.getStringExtra(CalendarContract.Events.TITLE) == poster.title)
    check(event.getStringExtra(CalendarContract.Events.EVENT_LOCATION) == poster.location)
    val start = event.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME,0)
    check(start == poster.start(zone))
    check(event.getLongExtra(CalendarContract.EXTRA_EVENT_END_TIME,0) == start + 3600000)
    check(PosterFiles.event(poster.copy(details = "tomorrow"),zone) == null)
    results.putString("poster_calendar_draft","PASS")
}
