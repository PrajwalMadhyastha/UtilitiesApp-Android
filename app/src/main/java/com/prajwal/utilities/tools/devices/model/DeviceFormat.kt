package com.prajwal.utilities.tools.devices.model

import com.prajwal.utilities.tools.devices.data.network.DeviceEvent
import com.prajwal.utilities.tools.devices.data.network.PowerSample
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/** Pure display helpers for the Devices tool. Everything is shown in IST. */
object DeviceFormat {

    val IST: ZoneId = ZoneId.of("Asia/Kolkata")

    // ── Times ────────────────────────────────────────────────────────

    /** Parses the bridge's ISO 8601 times; a time without an offset is taken as IST. */
    fun parseTime(iso: String?): ZonedDateTime? {
        if (iso.isNullOrBlank()) return null
        return try {
            OffsetDateTime.parse(iso).atZoneSameInstant(IST)
        } catch (e: Exception) {
            try {
                LocalDateTime.parse(iso).atZone(IST)
            } catch (e2: Exception) {
                null
            }
        }
    }

    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
    private val dayTimeFmt = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)

    /** "14:05" today, "Yesterday 14:05", otherwise "18 Dec, 14:05". */
    fun formatDateTime(iso: String?, now: ZonedDateTime = ZonedDateTime.now(IST)): String {
        val t = parseTime(iso) ?: return iso ?: "—"
        val days = Duration.between(t.toLocalDate().atStartOfDay(IST), now.toLocalDate().atStartOfDay(IST)).toDays()
        return when (days) {
            0L -> t.format(timeFmt)
            1L -> "Yesterday ${t.format(timeFmt)}"
            else -> t.format(dayTimeFmt)
        }
    }

    /** "just now", "5 min ago", "3 h ago", "2 days ago". */
    fun formatAgo(iso: String?, now: ZonedDateTime = ZonedDateTime.now(IST)): String {
        val t = parseTime(iso) ?: return "unknown"
        val secs = Duration.between(t, now).seconds
        return when {
            secs < 60 -> "just now"
            secs < 3600 -> "${secs / 60} min ago"
            secs < 86_400 -> "${secs / 3600} h ago"
            else -> {
                val d = secs / 86_400
                if (d == 1L) "1 day ago" else "$d days ago"
            }
        }
    }

    /** Remaining countdown as "1:05:09" or "4:09". */
    fun formatCountdown(seconds: Int): String {
        val s = seconds.coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) String.format(Locale.ENGLISH, "%d:%02d:%02d", h, m, sec)
        else String.format(Locale.ENGLISH, "%d:%02d", m, sec)
    }

    /** "30 min", "1 h", "1 h 30 min" for presets and confirmations. */
    fun formatDurationShort(seconds: Int): String {
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        return when {
            h > 0 && m > 0 -> "$h h $m min"
            h > 0 -> "$h h"
            else -> "$m min"
        }
    }

    /** Parses "HH:MM" into hour/minute, or null if malformed. */
    fun parseHhMm(time: String): Pair<Int, Int>? {
        val parts = time.trim().split(":")
        if (parts.size < 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return h to m
    }

    fun formatHhMm(hour: Int, minute: Int): String = String.format(Locale.ENGLISH, "%02d:%02d", hour, minute)

    // ── Schedule days (0 = Mon … 6 = Sun) ────────────────────────────

    val DAY_SHORT = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    val EVERY_DAY = setOf(0, 1, 2, 3, 4, 5, 6)
    val WEEKDAYS = setOf(0, 1, 2, 3, 4)
    val WEEKENDS = setOf(5, 6)

    fun daysSummary(days: Collection<Int>): String {
        val set = days.filter { it in 0..6 }.toSet()
        return when (set) {
            EVERY_DAY -> "Every day"
            WEEKDAYS -> "Weekdays"
            WEEKENDS -> "Weekends"
            emptySet<Int>() -> "Never"
            else -> set.sorted().joinToString(", ") { DAY_SHORT[it] }
        }
    }

    fun actionLabel(action: String): String = when (action) {
        "on" -> "Turn on"
        "off" -> "Turn off"
        "toggle" -> "Toggle"
        else -> action
    }

    // ── Plug settings ────────────────────────────────────────────────

    val POWER_ON_BEHAVIOURS = listOf(
        "power_off" to "Stay off",
        "power_on" to "Turn on",
        "memory" to "Restore last state"
    )

    val LED_MODES = listOf(
        "relay" to "Shows on/off",
        "pos" to "Locator (lit when off)",
        "none" to "Off"
    )

    fun powerOnBehaviourLabel(value: String?): String =
        POWER_ON_BEHAVIOURS.firstOrNull { it.first == value }?.second ?: value ?: "Unknown"

    fun ledModeLabel(value: String?): String =
        LED_MODES.firstOrNull { it.first == value }?.second ?: value ?: "Unknown"

    // ── Faults and events ────────────────────────────────────────────

    /** over_current → "Over current". */
    fun faultLabel(fault: String): String =
        fault.replace('_', ' ').trim().replaceFirstChar { it.uppercase() }

    /**
     * Friendly wording for an activity-log entry, driven by `source` / `schedule_*` (bridge 0.2+).
     * `detail` is only read for what has no structured field: fault names, the offline reason and
     * a failed schedule's error.
     */
    fun eventText(event: DeviceEvent): String {
        val detail = event.detail.trim()
        return when (event.kind) {
            "on", "off" -> {
                val verb = if (event.kind == "on") "Turned on" else "Turned off"
                when (event.source) {
                    "api" -> "$verb from the app"
                    "device" -> "$verb (button / app)"
                    "schedule" -> "$verb by ${scheduleRef(event)}"
                    else -> verb
                }
            }
            "online" -> "Came back online"
            "offline" -> "Went offline"
            "fault" -> if (detail.isEmpty()) "Fault" else "Fault: " +
                detail.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    .joinToString(", ") { faultLabel(it).lowercase() }
            // Only shown when the run didn't change the state (see mergeScheduleEvents).
            "schedule" -> {
                val action = detail.substringAfterLast("->", "").trim()
                val already = when (action) {
                    "on" -> " (already on)"
                    "off" -> " (already off)"
                    else -> ""
                }
                "${scheduleRef(event).replaceFirstChar { it.uppercase() }} ran$already"
            }
            "schedule_failed" -> {
                val error = scheduleError(event)
                "${scheduleRef(event).replaceFirstChar { it.uppercase() }} failed" +
                    (error?.let { ": $it" } ?: "")
            }
            else -> listOf(event.kind.replace('_', ' ').replaceFirstChar { it.uppercase() }, detail)
                .filter { it.isNotBlank() }.joinToString(": ")
        }
    }

    /** "schedule 'Lights off'", or "a deleted schedule" once it's gone. */
    private fun scheduleRef(event: DeviceEvent): String = when {
        !event.scheduleName.isNullOrBlank() -> "schedule '${event.scheduleName}'"
        event.scheduleId != null -> "a deleted schedule (#${event.scheduleId})"
        else -> "a schedule"
    }

    /** The error from a schedule_failed detail: "#<id> <name>: <error>". */
    private fun scheduleError(event: DeviceEvent): String? {
        val detail = event.detail.trim()
        val prefix = "#${event.scheduleId} ${event.scheduleName.orEmpty()}:"
        val error = if (event.scheduleName != null && detail.startsWith(prefix)) {
            detail.removePrefix(prefix)
        } else {
            detail.substringAfter(": ", "")
        }
        return error.trim().takeIf { it.isNotEmpty() }
    }

    /**
     * A schedule run that changes the state logs two events with the same time: the on/off
     * switch (source "schedule") and a "schedule" record. Keeps only the switch in that case, so
     * the log reads "Turned off by schedule 'Lights off'" once. A run that changed nothing keeps
     * its "schedule" record.
     */
    fun mergeScheduleEvents(events: List<DeviceEvent>): List<DeviceEvent> {
        val switches = events
            .filter { (it.kind == "on" || it.kind == "off") && it.source == "schedule" && it.scheduleId != null }
            .map { it.scheduleId to it.time }
            .toSet()
        return events.filterNot { it.kind == "schedule" && (it.scheduleId to it.time) in switches }
    }

    enum class EventTone { ON, OFF, WARNING, NEUTRAL }

    fun eventTone(kind: String): EventTone = when (kind) {
        "on", "online" -> EventTone.ON
        "off" -> EventTone.OFF
        "offline", "fault", "schedule_failed" -> EventTone.WARNING
        else -> EventTone.NEUTRAL
    }

    // ── Readings and energy ──────────────────────────────────────────

    fun formatWatts(w: Double?): String = when {
        w == null -> "—"
        abs(w) >= 100 -> String.format(Locale.ENGLISH, "%.0f W", w)
        else -> String.format(Locale.ENGLISH, "%.1f W", w)
    }

    fun formatVolts(v: Double?): String = v?.let { String.format(Locale.ENGLISH, "%.0f V", it) } ?: "—"

    fun formatAmps(currentMa: Int?): String =
        currentMa?.let { String.format(Locale.ENGLISH, "%.3f A", it / 1000.0) } ?: "—"

    fun formatKwh(kwh: Double): String = when {
        kwh == 0.0 -> "0 kWh"
        kwh < 0.1 -> String.format(Locale.ENGLISH, "%.0f Wh", kwh * 1000)
        kwh < 10 -> String.format(Locale.ENGLISH, "%.2f kWh", kwh)
        else -> String.format(Locale.ENGLISH, "%.1f kWh", kwh)
    }

    /** Small amounts (a few rupees a month) need paise, so this doesn't use lakh/crore formatting. */
    fun formatCost(amount: Double, currency: String): String {
        val symbol = when (currency.uppercase()) {
            "INR" -> "₹"
            "USD" -> "$"
            "EUR" -> "€"
            "GBP" -> "£"
            else -> "$currency "
        }
        return symbol + String.format(Locale.ENGLISH, "%,.2f", amount)
    }

    private val dayLabelFmt = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val monthLabelFmt = DateTimeFormatter.ofPattern("MMM yy", Locale.ENGLISH)

    /** "2026-12-20" → "20 Dec"; "2026-12" → "Dec 26"; anything else is shown as-is. */
    fun bucketLabel(period: String): String = try {
        when (period.length) {
            10 -> LocalDate.parse(period).format(dayLabelFmt)
            7 -> YearMonth.parse(period).format(monthLabelFmt)
            else -> period
        }
    } catch (e: Exception) {
        period
    }

    /**
     * Places power samples on a 0..1 x-axis spanning the [hours] before [now]. Samples outside
     * the window or with unparseable times are dropped.
     */
    fun powerChartPoints(
        samples: List<PowerSample>,
        now: ZonedDateTime,
        hours: Int = 24
    ): List<Pair<Float, Double>> {
        val windowStart = now.minusHours(hours.toLong())
        val spanSecs = hours * 3600f
        return samples.mapNotNull { s ->
            val t = parseTime(s.time) ?: return@mapNotNull null
            val x = Duration.between(windowStart, t).seconds / spanSecs
            if (x < 0f || x > 1.0001f) null else x.coerceAtMost(1f) to s.powerW
        }.sortedBy { it.first }
    }

    /** A gap longer than this many minutes breaks the power line. */
    fun powerGapThreshold(hours: Int = 24, gapMinutes: Int = 5): Float = gapMinutes / (hours * 60f)
}
