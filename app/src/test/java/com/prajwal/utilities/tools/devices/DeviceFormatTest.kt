package com.prajwal.utilities.tools.devices

import com.prajwal.utilities.tools.devices.data.DevicesRepository
import com.prajwal.utilities.tools.devices.data.network.DeviceEvent
import com.prajwal.utilities.tools.devices.data.network.PlugState
import com.prajwal.utilities.tools.devices.data.network.PowerSample
import com.prajwal.utilities.tools.devices.data.network.Schedule
import com.prajwal.utilities.tools.devices.data.network.SchedulePatch
import com.prajwal.utilities.tools.devices.data.network.ScheduleRequest
import com.prajwal.utilities.tools.devices.model.DeviceFormat
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime

class DeviceFormatTest {

    private val now: ZonedDateTime = ZonedDateTime.of(2026, 12, 20, 14, 0, 0, 0, DeviceFormat.IST)

    @Test
    fun `day shortcuts are named`() {
        assertEquals("Every day", DeviceFormat.daysSummary(listOf(0, 1, 2, 3, 4, 5, 6)))
        assertEquals("Weekdays", DeviceFormat.daysSummary(listOf(4, 3, 2, 1, 0)))
        assertEquals("Weekends", DeviceFormat.daysSummary(listOf(6, 5)))
        assertEquals("Mon, Wed, Fri", DeviceFormat.daysSummary(listOf(4, 0, 2)))
        assertEquals("Never", DeviceFormat.daysSummary(emptyList()))
    }

    private fun ev(
        kind: String, detail: String = "", source: String? = null,
        scheduleId: Int? = null, scheduleName: String? = null, time: String = "2026-12-20T18:30:00+05:30"
    ) = DeviceEvent(time, kind, detail, source, scheduleId, scheduleName)

    @Test
    fun `event wording follows source and schedule fields`() {
        fun text(e: DeviceEvent) = DeviceFormat.eventText(e)
        assertEquals("Turned on (button / app)", text(ev("on", "push", source = "device")))
        assertEquals("Turned off from the app", text(ev("off", "command", source = "api")))
        assertEquals("Turned off by schedule 'Lights off'", text(ev("off", "status", "schedule", 2, "Lights off")))
        assertEquals("Turned on by a deleted schedule (#7)", text(ev("on", "status", "schedule", 7, null)))
        assertEquals("Went offline", text(ev("offline", "timed out")))
        assertEquals("Came back online", text(ev("online", "status")))
        assertEquals("Fault: over current, low voltage", text(ev("fault", "over_current,low_voltage", "device")))
        assertEquals(
            "Schedule 'Lights off' ran (already off)",
            text(ev("schedule", "#2 Lights off -> off", "schedule", 2, "Lights off"))
        )
        assertEquals(
            "Schedule 'Lights: night' failed: plug offline",
            text(ev("schedule_failed", "#3 Lights: night: plug offline", "schedule", 3, "Lights: night"))
        )
        assertEquals(
            "A deleted schedule (#3) failed: plug offline",
            text(ev("schedule_failed", "#3 Old: plug offline", "schedule", 3, null))
        )
        assertEquals("Something new: x", text(ev("something_new", "x")))
    }

    @Test
    fun `a schedule run that switched the plug shows once`() {
        val switched = ev("off", "status", "schedule", 2, "Lights off")
        val record = ev("schedule", "#2 Lights off -> off", "schedule", 2, "Lights off")
        val noChange = ev("schedule", "#1 Lights on -> on", "schedule", 1, "Lights on", time = "2026-12-20T09:00:00+05:30")
        val merged = DeviceFormat.mergeScheduleEvents(listOf(switched, record, noChange))
        assertEquals(listOf(switched, noChange), merged)
    }

    @Test
    fun `times are shown in IST whatever offset the bridge sends`() {
        assertEquals("13:57", DeviceFormat.formatDateTime("2026-12-20T13:57:10+05:30", now))
        assertEquals("13:57", DeviceFormat.formatDateTime("2026-12-20T08:27:10Z", now))
        assertEquals("Yesterday 18:30", DeviceFormat.formatDateTime("2026-12-19T18:30:00+05:30", now))
        assertEquals("17 Dec, 09:00", DeviceFormat.formatDateTime("2026-12-17T09:00:00.123456+05:30", now))
        assertEquals("13:00", DeviceFormat.formatDateTime("2026-12-20T13:00:00", now)) // no offset → IST
        assertEquals("5 min ago", DeviceFormat.formatAgo("2026-12-20T13:55:00+05:30", now))
        assertEquals("2 days ago", DeviceFormat.formatAgo("2026-12-18T13:00:00+05:30", now))
    }

    @Test
    fun `countdown and duration formatting`() {
        assertEquals("29:59", DeviceFormat.formatCountdown(1799))
        assertEquals("1:00:05", DeviceFormat.formatCountdown(3605))
        assertEquals("0:00", DeviceFormat.formatCountdown(-3))
        assertEquals("30 min", DeviceFormat.formatDurationShort(1800))
        assertEquals("2 h", DeviceFormat.formatDurationShort(7200))
        assertEquals("1 h 30 min", DeviceFormat.formatDurationShort(5400))
    }

    @Test
    fun `hh mm parsing`() {
        assertEquals(18 to 30, DeviceFormat.parseHhMm("18:30"))
        assertEquals(9 to 0, DeviceFormat.parseHhMm("09:00"))
        assertNull(DeviceFormat.parseHhMm("24:00"))
        assertNull(DeviceFormat.parseHhMm("nope"))
        assertEquals("07:05", DeviceFormat.formatHhMm(7, 5))
    }

    @Test
    fun `readings, energy and labels`() {
        assertEquals("12.4 W", DeviceFormat.formatWatts(12.43))
        assertEquals("—", DeviceFormat.formatWatts(null))
        assertEquals("231 V", DeviceFormat.formatVolts(231.2))
        assertEquals("0.061 A", DeviceFormat.formatAmps(61))
        assertEquals("0 kWh", DeviceFormat.formatKwh(0.0))
        assertEquals("45 Wh", DeviceFormat.formatKwh(0.045))
        assertEquals("1.25 kWh", DeviceFormat.formatKwh(1.25))
        assertEquals("₹2.25", DeviceFormat.formatCost(2.25, "INR"))
        assertEquals("20 Dec", DeviceFormat.bucketLabel("2026-12-20"))
        assertEquals("Dec 26", DeviceFormat.bucketLabel("2026-12"))
        assertEquals("weird", DeviceFormat.bucketLabel("weird"))
        assertEquals("Over current", DeviceFormat.faultLabel("over_current"))
        assertEquals("Restore last state", DeviceFormat.powerOnBehaviourLabel("memory"))
        assertEquals("Locator (lit when off)", DeviceFormat.ledModeLabel("pos"))
    }

    @Test
    fun `power samples map onto a 24 h axis and drop out-of-window points`() {
        val samples = listOf(
            PowerSample("2026-12-20T14:00:00+05:30", true, 12.0),
            PowerSample("2026-12-19T14:00:00+05:30", false, 0.0),
            PowerSample("2026-12-20T02:00:00+05:30", true, 11.0),
            PowerSample("2026-12-18T10:00:00+05:30", true, 9.0), // too old
            PowerSample("garbage", true, 1.0)
        )
        val points = DeviceFormat.powerChartPoints(samples, now, 24)
        assertEquals(listOf(0f, 0.5f, 1f), points.map { it.first })
        assertEquals(11.0, points[1].second, 0.0)
        assertEquals(5f / 1440f, DeviceFormat.powerGapThreshold(24), 1e-6f)
    }

    @Test
    fun `schedule edit sends only what changed`() {
        val existing = Schedule(id = 3, plugId = "aquarium", name = "Test", time = "07:00", days = listOf(0, 1), action = "on")
        val patch = PlugDetailViewModel.schedulePatch(
            existing,
            ScheduleRequest(name = "Test", time = "07:15", days = listOf(1, 0), action = "on", enabled = true)
        )
        assertEquals(SchedulePatch(time = "07:15"), patch)
    }

    @Test
    fun `countdown counts down to countdown_ends_at`() {
        val now = ZonedDateTime.of(2026, 12, 20, 14, 0, 0, 0, DeviceFormat.IST).toInstant().toEpochMilli()
        val plug = PlugState(
            id = "aquarium", name = "A", online = true, isOn = true,
            countdownS = 999, countdownEndsAt = "2026-12-20T14:02:00+05:30"
        )
        val ends = PlugDetailViewModel.countdownEndsAtMs(plug, now)
        assertEquals(now + 120_000L, ends) // ends_at wins over countdown_s

        val vm = PlugDetailViewModel("aquarium", DevicesRepository(emptyFlow())) { now }
        val state = PlugDetailUiState(plugId = "aquarium", plug = plug, countdownEndsAtMs = ends)
        assertEquals(120, vm.countdownRemaining(state, now))
        assertEquals(90, vm.countdownRemaining(state, now + 30_000L))
        assertEquals(1, vm.countdownRemaining(state, now + 119_500L))
        assertEquals(0, vm.countdownRemaining(state, now + 500_000L))

        // Older bridge without ends_at: fall back to countdown_s; nothing running → null.
        assertEquals(now + 60_000L, PlugDetailViewModel.countdownEndsAtMs(plug.copy(countdownEndsAt = null, countdownS = 60), now))
        assertNull(PlugDetailViewModel.countdownEndsAtMs(plug.copy(countdownEndsAt = null, countdownS = 0), now))
        assertNull(PlugDetailViewModel.countdownEndsAtMs(plug.copy(countdownEndsAt = "2026-12-20T13:00:00+05:30"), now))
        assertTrue(vm.countdownRemaining(state.copy(countdownEndsAtMs = null), now) == 0)
    }
}
