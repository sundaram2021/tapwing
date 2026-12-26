package io.github.sundaram2021.tapwing

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.AudioManager
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars as C
import android.provider.CalendarContract.Events as E
import io.github.sundaram2021.tapwing.core.DeviceChange
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** Opt-in only, on a disposable emulator with calendar permissions. */
fun checkDeviceChanges(context: Context, results: Bundle) = runBlocking {
    check(android.os.Build.FINGERPRINT.contains("generic") || android.os.Build.MODEL.contains("sdk"))
    val changes = DeviceChanges(context)
    val audio = context.getSystemService(AudioManager::class.java)
    val stream = AudioManager.STREAM_MUSIC
    val original = audio.getStreamVolume(stream)
    try {
        val volume = checkNotNull(changes.prepare(DeviceChange.Volume(if (original == 0) 30 else 0)))
        check(audio.getStreamVolume(stream) == original)
        check(volume.apply { true }.verified)
        check(audio.getStreamVolume(stream) != original)
        check(volume.apply { true }.message.contains("Review again"))
        results.putString("volume", "PASS")
    } finally {
        audio.setStreamVolume(stream, original, 0)
    }
    val resolver = context.contentResolver
    val name = "Tapwing-test-" + UUID.randomUUID()
    val local = CalendarContract.ACCOUNT_TYPE_LOCAL
    val calendars = C.CONTENT_URI.buildUpon()
        .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
        .appendQueryParameter(C.ACCOUNT_NAME, name)
        .appendQueryParameter(C.ACCOUNT_TYPE, local).build()
    val calendar = checkNotNull(resolver.insert(calendars, ContentValues().apply {
        put(C.ACCOUNT_NAME, name)
        put(C.ACCOUNT_TYPE, local)
        put(C.OWNER_ACCOUNT, name)
        put(C.NAME, name)
        put(C.CALENDAR_DISPLAY_NAME, name)
        put(C.CALENDAR_ACCESS_LEVEL, C.CAL_ACCESS_OWNER)
        put(C.CALENDAR_COLOR, 0xff225588.toInt())
        put(C.VISIBLE, 1)
        put(C.SYNC_EVENTS, 1)
    }))
    val id = ContentUris.parseId(calendar)
    try {
        val zone = ZoneId.systemDefault()
        val start = LocalDate.now(zone).atTime(11, 0).atZone(zone)
        val values = ContentValues().apply {
            put(E.CALENDAR_ID, id)
            put(E.TITLE, name)
            put(E.DTSTART, start.toInstant().toEpochMilli())
            put(E.DTEND, start.plusHours(1).toInstant().toEpochMilli())
            put(E.EVENT_TIMEZONE, zone.id)
        }
        val event = checkNotNull(resolver.insert(E.CONTENT_URI, values))
        val move = DeviceChange.Move(name)
        val found = checkNotNull(changes.today(name))
        check(found.slot.start == start.toInstant().toEpochMilli())
        check(changes.prepare(move,found.copy(id = -1L)) == null)
        val stale = checkNotNull(changes.prepare(move,found))
        val duplicate = checkNotNull(resolver.insert(E.CONTENT_URI, values))
        check(changes.today(name) == null)
        check(changes.prepare(move) == null)
        check(stale.apply { true }.message.contains("Review again"))
        resolver.delete(duplicate, null, null)
        val review = checkNotNull(changes.prepare(move,found))
        results.putString("calendar_reference","PASS")
        check(!review.apply { false }.verified)
        check(changes.today(found.title) == found)
        results.putString("calendar_revoked_at_commit","PASS")
        check(review.apply { true }.verified)
        resolver.query(event, arrayOf(E.DTSTART), null, null, null)!!.use {
            check(it.moveToFirst() && it.getLong(0) == start.plusDays(1).toInstant().toEpochMilli())
        }
        check(review.apply { true }.message.contains("Review again"))
        results.putString("calendar_move", "PASS")
    } finally {
        resolver.delete(ContentUris.withAppendedId(calendars, id), null, null)
    }
}
