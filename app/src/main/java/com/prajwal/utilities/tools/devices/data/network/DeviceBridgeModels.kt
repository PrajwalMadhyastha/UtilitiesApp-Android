package com.prajwal.utilities.tools.devices.data.network

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

// Models mirror the device-bridge OpenAPI spec (GET /openapi.json, bridge v0.1.0).
// Fields the spec marks nullable are nullable here; anything the bridge might add later is ignored.

@JsonClass(generateAdapter = true)
data class DeviceSummary(
    val id: String,
    /** "plug" today; "scale" / "vacuum" later. Kept as a string so unknown types still parse. */
    val type: String,
    val name: String,
    val online: Boolean,
    /** Plugs only (null for other types). */
    @Json(name = "is_on") val isOn: Boolean? = null,
    /** Plugs only (null for other types). */
    @Json(name = "power_w") val powerW: Double? = null
) {
    val isPlug: Boolean get() = type == TYPE_PLUG

    companion object {
        const val TYPE_PLUG = "plug"
    }
}

@JsonClass(generateAdapter = true)
data class PlugState(
    val id: String,
    val name: String,
    val online: Boolean,
    @Json(name = "last_seen") val lastSeen: String? = null,
    @Json(name = "is_on") val isOn: Boolean? = null,
    @Json(name = "power_w") val powerW: Double? = null,
    @Json(name = "current_ma") val currentMa: Int? = null,
    @Json(name = "voltage_v") val voltageV: Double? = null,
    /** Seconds until the plug flips state; 0 or null = no countdown. */
    @Json(name = "countdown_s") val countdownS: Int? = null,
    /** ISO 8601 time the running countdown ends; null if none. Preferred over [countdownS]. */
    @Json(name = "countdown_ends_at") val countdownEndsAt: String? = null,
    val faults: List<String> = emptyList()
)

@JsonClass(generateAdapter = true)
data class CountdownRequest(val seconds: Int)

@JsonClass(generateAdapter = true)
data class PlugSettings(
    /** power_off | power_on | memory */
    @Json(name = "power_on_behaviour") val powerOnBehaviour: String? = null,
    /** relay | pos | none */
    @Json(name = "led_mode") val ledMode: String? = null,
    @Json(name = "child_lock") val childLock: Boolean? = null
)

/** PATCH body: null fields are left out by Moshi, so only the changed setting is sent. */
@JsonClass(generateAdapter = true)
data class PlugSettingsPatch(
    @Json(name = "power_on_behaviour") val powerOnBehaviour: String? = null,
    @Json(name = "led_mode") val ledMode: String? = null,
    @Json(name = "child_lock") val childLock: Boolean? = null
)

@JsonClass(generateAdapter = true)
data class Schedule(
    val id: Int,
    @Json(name = "plug_id") val plugId: String,
    val name: String = "",
    /** HH:MM, 24 h, IST. */
    val time: String,
    /** 0 = Mon … 6 = Sun. */
    val days: List<Int> = ALL_DAYS,
    /** on | off | toggle */
    val action: String,
    val enabled: Boolean = true,
    @Json(name = "last_run") val lastRun: String? = null
) {
    companion object {
        val ALL_DAYS = listOf(0, 1, 2, 3, 4, 5, 6)
    }
}

@JsonClass(generateAdapter = true)
data class ScheduleRequest(
    val name: String = "",
    val time: String,
    val days: List<Int>,
    val action: String,
    val enabled: Boolean = true
)

/** PATCH body for a schedule: send only what changed. */
@JsonClass(generateAdapter = true)
data class SchedulePatch(
    val name: String? = null,
    val time: String? = null,
    val days: List<Int>? = null,
    val action: String? = null,
    val enabled: Boolean? = null
)

@JsonClass(generateAdapter = true)
data class EnergyBucket(
    /** "YYYY-MM-DD" for day buckets, "YYYY-MM" for month buckets. */
    val period: String,
    val kwh: Double,
    @Json(name = "kwh_reported") val kwhReported: Double = 0.0,
    @Json(name = "kwh_estimated") val kwhEstimated: Double = 0.0,
    val cost: Double = 0.0
)

@JsonClass(generateAdapter = true)
data class EnergySummary(
    val period: String,
    val currency: String,
    @Json(name = "rate_per_kwh") val ratePerKwh: Double,
    @Json(name = "total_kwh") val totalKwh: Double,
    @Json(name = "total_cost") val totalCost: Double,
    val buckets: List<EnergyBucket> = emptyList()
)

@JsonClass(generateAdapter = true)
data class PowerSample(
    val time: String,
    @Json(name = "is_on") val isOn: Boolean,
    @Json(name = "power_w") val powerW: Double,
    @Json(name = "voltage_v") val voltageV: Double = 0.0,
    @Json(name = "current_ma") val currentMa: Int = 0
)

@JsonClass(generateAdapter = true)
data class DeviceEvent(
    val time: String,
    /** on | off | online | offline | fault | schedule | schedule_failed (others tolerated). */
    val kind: String,
    /** Free text kept for compatibility; use [source] / [scheduleId] / [scheduleName] instead. */
    val detail: String = "",
    /** api | device | schedule; null for online/offline. */
    val source: String? = null,
    /** Set when [source] is "schedule" (the schedule may since have been deleted). */
    @Json(name = "schedule_id") val scheduleId: Int? = null,
    /** The schedule's current name, or null if it has been deleted. */
    @Json(name = "schedule_name") val scheduleName: String? = null
)

@JsonClass(generateAdapter = true)
data class HealthResponse(
    val ok: Boolean = false,
    val version: String? = null,
    val time: String? = null
)
