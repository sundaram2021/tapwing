package io.github.sundaram2021.tapwing

import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.Context
import android.media.AudioManager
import android.provider.CalendarContract
import android.provider.CalendarContract.Events as E
import io.github.sundaram2021.tapwing.core.DeviceChange
import io.github.sundaram2021.tapwing.core.TimeSlot
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

data class ChangeResult(val message: String, val verified: Boolean = false)

class ChangeReview(val detail: String, val button: String, val apply: suspend (() -> Boolean) -> ChangeResult)

class DeviceChanges(private val context: Context) {
    private val resolver get() = context.contentResolver

    fun prepare(change: DeviceChange, expected: Event? = null): ChangeReview? = when (change) {
        is DeviceChange.Volume -> volume(change.percent)
        is DeviceChange.Move -> move(change.title,expected)
    }

    private fun volume(percent: Int): ChangeReview? {
        val audio = context.getSystemService(AudioManager::class.java)
        if (audio.isVolumeFixed) return null
        val stream = AudioManager.STREAM_MUSIC
        val before = audio.getStreamVolume(stream)
        val max = audio.getStreamMaxVolume(stream)
        val target = (percent * max / 100f).roundToInt()
        return ChangeReview("Media volume on the current output: $before/$max → $target/$max ($percent% requested)",
            "Set media volume") {
            if (audio.getStreamVolume(stream) != before || audio.getStreamMaxVolume(stream) != max) {
                ChangeResult("Volume changed. Review again.")
            } else {
                currentCoroutineContext().ensureActive()
                audio.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
                val actual = audio.getStreamVolume(stream)
                if (actual == target) ChangeResult("Verified media volume: $actual/$max.", verified = true)
                else ChangeResult("Android reports $actual/$max. The requested volume wasn’t verified.")
            }
        }
    }

    data class Event(val id: Long, val calendar: Long, val name: String, val account: String,
                             val title: String, val slot: TimeSlot, val zone: String)

    private fun find(title: String, day: LocalDate, zone: ZoneId): Event? {
        val columns = arrayOf(E._ID, E.CALENDAR_ID, E.CALENDAR_DISPLAY_NAME, E.ACCOUNT_NAME,
            E.TITLE, E.DTSTART, E.DTEND, E.EVENT_TIMEZONE, E.ACCOUNT_TYPE, E.CALENDAR_ACCESS_LEVEL,
            E.ALL_DAY, E.RRULE, E.RDATE, E.ORIGINAL_ID, E.STATUS, E.VISIBLE)
        val where = "${E.TITLE} = ? COLLATE NOCASE AND ${E.DTSTART} >= ? AND ${E.DTSTART} < ? AND ${E.DELETED}=0"
        fun epoch(date: LocalDate) = date.atStartOfDay(zone).toInstant().toEpochMilli().toString()
        return resolver.query(E.CONTENT_URI, columns, where, arrayOf(title, epoch(day), epoch(day.plusDays(1))), null)?.use {
            if (!it.moveToFirst() || !it.isLast || it.getString(8) != CalendarContract.ACCOUNT_TYPE_LOCAL ||
                it.getInt(9) < CalendarContract.Calendars.CAL_ACCESS_OWNER || it.getInt(10) != 0 ||
                !it.getString(11).isNullOrBlank() || !it.getString(12).isNullOrBlank() || !it.isNull(13) ||
                it.getInt(14) == E.STATUS_CANCELED || it.getInt(15) != 1 || it.isNull(6)) return null
            Event(it.getLong(0), it.getLong(1), it.getString(2), it.getString(3), it.getString(4),
                TimeSlot(it.getLong(5), it.getLong(6)), it.getString(7))
        }
    }

    fun today(title: String): Event? {
        val zone = ZoneId.systemDefault()
        return find(title,LocalDate.now(zone),zone)
    }

    private fun move(title: String, expected: Event?): ChangeReview? {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val event = find(title, today, zone) ?: return null
        if (expected != null && expected != event) return null
        val next = event.slot.tomorrow(zone) ?: return null
        val attendees = CalendarContract.Attendees.CONTENT_URI
        val match = "${CalendarContract.Attendees.EVENT_ID}=?"
        val args = arrayOf(event.id.toString())
        if (resolver.query(attendees, arrayOf(CalendarContract.Attendees._ID), match, args, null)
                ?.use { it.moveToFirst() } != false) return null
        val format = DateTimeFormatter.ofPattern("EEE d MMM HH:mm").withZone(zone)
        fun time(ms: Long) = format.format(Instant.ofEpochMilli(ms))
        val detail = "Local calendar: ${event.name} · ${event.account}\n${event.title}\n" +
            "${time(event.slot.start)} – ${time(event.slot.end)}\n→ ${time(next.start)} – ${time(next.end)} ($zone)"
        return ChangeReview(detail, "Move event") { authorized ->
            if (ZoneId.systemDefault() != zone || LocalDate.now(zone) != today || find(title, today, zone) != event) {
                ChangeResult("Event or time changed. Review again.")
            } else {
                val uri = ContentUris.withAppendedId(E.CONTENT_URI, event.id)
                val guard = ContentProviderOperation.newAssertQuery(uri)
                    .withValue(E.CALENDAR_ID, event.calendar).withValue(E.TITLE, event.title)
                    .withValue(E.DTSTART, event.slot.start).withValue(E.DTEND, event.slot.end)
                    .withValue(E.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
                    .withValue(E.ACCOUNT_NAME, event.account).withValue(E.EVENT_TIMEZONE, event.zone)
                    .withValue(E.DELETED, 0).withValue(E.ALL_DAY, 0).withValue(E.RRULE, null)
                    .withValue(E.RDATE, null).withExpectedCount(1).build()
                val alone = ContentProviderOperation.newAssertQuery(attendees)
                    .withSelection(match, args).withExpectedCount(0).build()
                val update = ContentProviderOperation.newUpdate(uri)
                    .withValue(E.DTSTART, next.start).withValue(E.DTEND, next.end).withExpectedCount(1).build()
                currentCoroutineContext().ensureActive()
                if (!authorized()) return@ChangeReview ChangeResult("Calendar authorization changed. Nothing moved.")
                currentCoroutineContext().ensureActive()
                resolver.applyBatch(CalendarContract.AUTHORITY, arrayListOf(guard, alone, update))
                if (find(title, today.plusDays(1), zone) == event.copy(slot = next)) {
                    ChangeResult("Verified move to ${time(next.start)}\n${event.title} · ${event.name}", verified = true)
                } else ChangeResult("Couldn’t verify the new time. Check Calendar before trying again.")
            }
        }
    }
}
