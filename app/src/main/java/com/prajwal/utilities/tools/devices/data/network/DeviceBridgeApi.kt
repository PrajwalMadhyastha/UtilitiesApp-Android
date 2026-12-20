package com.prajwal.utilities.tools.devices.data.network

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * device-bridge REST API (home server). Generic on purpose: scale and vacuum endpoints get
 * added here next to the plug ones when the bridge grows them.
 *
 * Every /api/v1 call takes the `Authorization: Bearer <token>` header explicitly so the
 * token is read fresh from settings on each call.
 */
interface DeviceBridgeApi {

    @GET("health")
    suspend fun health(): Response<HealthResponse>

    @GET("api/v1/devices")
    suspend fun devices(@Header("Authorization") auth: String): Response<List<DeviceSummary>>

    // ── Plugs ────────────────────────────────────────────────────────

    @GET("api/v1/plugs/{id}")
    suspend fun plug(@Header("Authorization") auth: String, @Path("id") id: String): Response<PlugState>

    /** [command] is on | off | toggle. */
    @POST("api/v1/plugs/{id}/{command}")
    suspend fun switchPlug(
        @Header("Authorization") auth: String,
        @Path("id") id: String,
        @Path("command") command: String
    ): Response<PlugState>

    @POST("api/v1/plugs/{id}/countdown")
    suspend fun countdown(
        @Header("Authorization") auth: String,
        @Path("id") id: String,
        @Body body: CountdownRequest
    ): Response<PlugState>

    @GET("api/v1/plugs/{id}/settings")
    suspend fun settings(@Header("Authorization") auth: String, @Path("id") id: String): Response<PlugSettings>

    @PATCH("api/v1/plugs/{id}/settings")
    suspend fun patchSettings(
        @Header("Authorization") auth: String,
        @Path("id") id: String,
        @Body body: PlugSettingsPatch
    ): Response<PlugSettings>

    @GET("api/v1/plugs/{id}/schedules")
    suspend fun schedules(@Header("Authorization") auth: String, @Path("id") id: String): Response<List<Schedule>>

    @POST("api/v1/plugs/{id}/schedules")
    suspend fun createSchedule(
        @Header("Authorization") auth: String,
        @Path("id") id: String,
        @Body body: ScheduleRequest
    ): Response<Schedule>

    @PATCH("api/v1/plugs/{id}/schedules/{sid}")
    suspend fun patchSchedule(
        @Header("Authorization") auth: String,
        @Path("id") id: String,
        @Path("sid") scheduleId: Int,
        @Body body: SchedulePatch
    ): Response<Schedule>

    @DELETE("api/v1/plugs/{id}/schedules/{sid}")
    suspend fun deleteSchedule(
        @Header("Authorization") auth: String,
        @Path("id") id: String,
        @Path("sid") scheduleId: Int
    ): Response<Unit>

    /** [period] is day | month; [count] days/months ending today (1–400). */
    @GET("api/v1/plugs/{id}/energy")
    suspend fun energy(
        @Header("Authorization") auth: String,
        @Path("id") id: String,
        @Query("period") period: String,
        @Query("count") count: Int
    ): Response<EnergySummary>

    @GET("api/v1/plugs/{id}/power")
    suspend fun power(
        @Header("Authorization") auth: String,
        @Path("id") id: String,
        @Query("hours") hours: Int
    ): Response<List<PowerSample>>

    @GET("api/v1/plugs/{id}/events")
    suspend fun events(
        @Header("Authorization") auth: String,
        @Path("id") id: String,
        @Query("limit") limit: Int
    ): Response<List<DeviceEvent>>
}
