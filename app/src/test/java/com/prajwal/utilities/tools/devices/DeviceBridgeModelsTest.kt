package com.prajwal.utilities.tools.devices

import com.prajwal.utilities.tools.devices.data.network.DeviceEvent
import com.prajwal.utilities.tools.devices.data.network.DeviceSummary
import com.prajwal.utilities.tools.devices.data.network.EnergySummary
import com.prajwal.utilities.tools.devices.data.network.PlugSettings
import com.prajwal.utilities.tools.devices.data.network.PlugSettingsPatch
import com.prajwal.utilities.tools.devices.data.network.PlugState
import com.prajwal.utilities.tools.devices.data.network.PowerSample
import com.prajwal.utilities.tools.devices.data.network.Schedule
import com.prajwal.utilities.tools.devices.data.network.SchedulePatch
import com.prajwal.utilities.tools.devices.data.network.ScheduleRequest
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Parses JSON shaped like the device-bridge OpenAPI spec through the app's generated adapters. */
class DeviceBridgeModelsTest {

    private val moshi = Moshi.Builder().build()

    private inline fun <reified T> list(json: String): List<T> =
        moshi.adapter<List<T>>(Types.newParameterizedType(List::class.java, T::class.java)).fromJson(json)!!

    @Test
    fun `devices list keeps unknown types`() {
        val devices = list<DeviceSummary>(
            """[{"id":"aquarium","type":"plug","name":"Aquarium light","online":true,"is_on":true,"power_w":10.4},
                {"id":"bia","type":"scale","name":"Scale","online":false,"is_on":null,"power_w":null},
                {"id":"robo","type":"vacuum","name":"Vacuum","online":true}]"""
        )
        assertEquals(3, devices.size)
        assertTrue(devices[0].isPlug)
        assertEquals(true, devices[0].isOn)
        assertEquals(10.4, devices[0].powerW!!, 0.0001)
        assertNull(devices[1].isOn)
        assertFalse(devices[2].isPlug)
        assertFalse(devices[1].isPlug)
        assertEquals("scale", devices[1].type)
    }

    @Test
    fun `plug state with every nullable field null`() {
        val state = moshi.adapter(PlugState::class.java).fromJson(
            """{"id":"aquarium","name":"Aquarium light","online":false,"last_seen":null,"is_on":null,
               "power_w":null,"current_ma":null,"voltage_v":null,"countdown_s":null,"faults":[]}"""
        )!!
        assertFalse(state.online)
        assertNull(state.isOn)
        assertNull(state.powerW)
        assertNull(state.countdownS)
        assertTrue(state.faults.isEmpty())
    }

    @Test
    fun `plug state with readings and faults`() {
        val state = moshi.adapter(PlugState::class.java).fromJson(
            """{"id":"aquarium","name":"Aquarium light","online":true,"last_seen":"2026-12-20T13:57:10+05:30",
               "is_on":true,"power_w":12.4,"current_ma":61,"voltage_v":231.2,"countdown_s":1800,
               "countdown_ends_at":"2026-12-20T14:27:10+05:30","faults":["over_current"],"some_future_field":1}"""
        )!!
        assertEquals(true, state.isOn)
        assertEquals(12.4, state.powerW!!, 0.0001)
        assertEquals(61, state.currentMa)
        assertEquals(1800, state.countdownS)
        assertEquals("2026-12-20T14:27:10+05:30", state.countdownEndsAt)
        assertEquals(listOf("over_current"), state.faults)
    }

    @Test
    fun `settings, schedules, energy, power and events parse`() {
        val settings = moshi.adapter(PlugSettings::class.java)
            .fromJson("""{"power_on_behaviour":"memory","led_mode":"relay","child_lock":false}""")!!
        assertEquals("memory", settings.powerOnBehaviour)
        assertEquals(false, settings.childLock)

        val schedules = list<Schedule>(
            """[{"id":1,"plug_id":"aquarium","name":"Lights on","time":"09:00","days":[0,1,2,3,4,5,6],
                 "action":"on","enabled":true,"last_run":"2026-12-20T09:00:00+05:30"},
                {"id":2,"plug_id":"aquarium","time":"18:30","action":"off","last_run":null}]"""
        )
        assertEquals("Lights on", schedules[0].name)
        assertEquals("", schedules[1].name)
        assertEquals(Schedule.ALL_DAYS, schedules[1].days)
        assertTrue(schedules[1].enabled)

        val energy = moshi.adapter(EnergySummary::class.java).fromJson(
            """{"period":"day","currency":"INR","rate_per_kwh":7.5,"total_kwh":0.3,"total_cost":2.25,
               "buckets":[{"period":"2026-12-20","kwh":0.3,"kwh_reported":0.0,"kwh_estimated":0.3,"cost":2.25}]}"""
        )!!
        assertEquals("INR", energy.currency)
        assertEquals(1, energy.buckets.size)
        assertEquals(0.3, energy.buckets[0].kwhEstimated, 0.0001)

        val power = list<PowerSample>(
            """[{"time":"2026-12-20T13:00:00+05:30","is_on":true,"power_w":12.1,"voltage_v":230.0,"current_ma":60}]"""
        )
        assertEquals(12.1, power[0].powerW, 0.0001)

        val events = list<DeviceEvent>(
            """[{"time":"2026-12-20T18:30:00+05:30","kind":"off","detail":"status","source":"schedule",
                 "schedule_id":2,"schedule_name":"Lights off"},
                {"time":"2026-12-20T14:10:00+05:30","kind":"online","detail":"status","source":null,
                 "schedule_id":null,"schedule_name":null},
                {"time":"2026-12-20T09:00:00+05:30","kind":"on","detail":"push"}]"""
        )
        assertEquals("schedule", events[0].source)
        assertEquals(2, events[0].scheduleId)
        assertEquals("Lights off", events[0].scheduleName)
        assertNull(events[1].source)
        assertNull(events[2].scheduleId) // pre-0.2 shape still parses
    }

    @Test
    fun `patch bodies leave out unset fields`() {
        val settingsJson = moshi.adapter(PlugSettingsPatch::class.java).toJson(PlugSettingsPatch(childLock = true))
        assertEquals("""{"child_lock":true}""", settingsJson)

        val scheduleJson = moshi.adapter(SchedulePatch::class.java).toJson(SchedulePatch(enabled = false))
        assertEquals("""{"enabled":false}""", scheduleJson)
    }

    @Test
    fun `schedule create body matches ScheduleIn`() {
        val json = moshi.adapter(ScheduleRequest::class.java)
            .toJson(ScheduleRequest(name = "Test", time = "07:05", days = listOf(5, 6), action = "toggle"))
        assertEquals("""{"name":"Test","time":"07:05","days":[5,6],"action":"toggle","enabled":true}""", json)
    }
}
