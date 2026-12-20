package com.prajwal.utilities.tools.devices

import com.prajwal.utilities.tools.devices.data.network.CountdownRequest
import com.prajwal.utilities.tools.devices.data.network.DeviceBridgeApi
import com.prajwal.utilities.tools.devices.data.network.DeviceEvent
import com.prajwal.utilities.tools.devices.data.network.DeviceSummary
import com.prajwal.utilities.tools.devices.data.network.EnergySummary
import com.prajwal.utilities.tools.devices.data.network.HealthResponse
import com.prajwal.utilities.tools.devices.data.network.PlugSettings
import com.prajwal.utilities.tools.devices.data.network.PlugSettingsPatch
import com.prajwal.utilities.tools.devices.data.network.PlugState
import com.prajwal.utilities.tools.devices.data.network.PowerSample
import com.prajwal.utilities.tools.devices.data.network.Schedule
import com.prajwal.utilities.tools.devices.data.network.SchedulePatch
import com.prajwal.utilities.tools.devices.data.network.ScheduleRequest
import retrofit2.Response

/** Fake bridge: records calls; [respond] decides each answer (or throws). */
internal class FakeApi(var respond: (call: String) -> Response<*>) : DeviceBridgeApi {
    val calls = mutableListOf<String>()
    val auths = mutableListOf<String>()

    @Suppress("UNCHECKED_CAST")
    private fun <T> answer(call: String, auth: String?): Response<T> {
        calls += call
        auth?.let { auths += it }
        return respond(call) as Response<T>
    }

    override suspend fun health(): Response<HealthResponse> = answer("health", null)
    override suspend fun devices(auth: String): Response<List<DeviceSummary>> = answer("devices", auth)
    override suspend fun plug(auth: String, id: String): Response<PlugState> = answer("plug:$id", auth)
    override suspend fun switchPlug(auth: String, id: String, command: String): Response<PlugState> =
        answer("switch:$id:$command", auth)
    override suspend fun countdown(auth: String, id: String, body: CountdownRequest): Response<PlugState> =
        answer("countdown:${body.seconds}", auth)
    override suspend fun settings(auth: String, id: String): Response<PlugSettings> = answer("settings", auth)
    override suspend fun patchSettings(auth: String, id: String, body: PlugSettingsPatch): Response<PlugSettings> =
        answer("patchSettings", auth)
    override suspend fun schedules(auth: String, id: String): Response<List<Schedule>> = answer("schedules", auth)
    override suspend fun createSchedule(auth: String, id: String, body: ScheduleRequest): Response<Schedule> =
        answer("createSchedule", auth)
    override suspend fun patchSchedule(auth: String, id: String, scheduleId: Int, body: SchedulePatch): Response<Schedule> =
        answer("patchSchedule:$scheduleId", auth)
    override suspend fun deleteSchedule(auth: String, id: String, scheduleId: Int): Response<Unit> =
        answer("deleteSchedule:$scheduleId", auth)
    override suspend fun energy(auth: String, id: String, period: String, count: Int): Response<EnergySummary> =
        answer("energy:$period:$count", auth)
    override suspend fun power(auth: String, id: String, hours: Int): Response<List<PowerSample>> =
        answer("power:$hours", auth)
    override suspend fun events(auth: String, id: String, limit: Int): Response<List<DeviceEvent>> =
        answer("events:$limit", auth)
}
