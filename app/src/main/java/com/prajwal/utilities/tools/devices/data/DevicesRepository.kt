package com.prajwal.utilities.tools.devices.data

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
import com.squareup.moshi.Moshi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.io.IOException
import java.net.UnknownServiceException
import java.util.concurrent.TimeUnit

enum class PlugCommand(val path: String) { ON("on"), OFF("off"), TOGGLE("toggle") }

enum class EnergyPeriod(val apiValue: String, val count: Int) {
    DAY("day", 30),
    MONTH("month", 12)
}

/**
 * Talks to the device-bridge. Reads the URL and token from [config] on every call, so a change
 * in settings applies immediately. [apiFactory] builds the Retrofit API for a base URL; tests
 * pass a fake.
 */
class DevicesRepository(
    private val config: Flow<BridgeConfig>,
    private val apiFactory: (baseUrl: String) -> DeviceBridgeApi = ::createApi
) {
    private var cachedBaseUrl: String? = null
    private var cachedApi: DeviceBridgeApi? = null

    suspend fun currentConfig(): BridgeConfig = config.first()

    // ── Bridge ───────────────────────────────────────────────────────

    /** GET /health: needs no token. */
    suspend fun health(): BridgeResult<HealthResponse> = call(requireToken = false) { api, _ -> api.health() }

    suspend fun devices(): BridgeResult<List<DeviceSummary>> = call { api, auth -> api.devices(auth) }

    // ── Plugs ────────────────────────────────────────────────────────

    suspend fun plug(id: String): BridgeResult<PlugState> = call { api, auth -> api.plug(auth, id) }

    suspend fun switchPlug(id: String, command: PlugCommand): BridgeResult<PlugState> =
        call { api, auth -> api.switchPlug(auth, id, command.path) }

    /** 0 cancels a running countdown. */
    suspend fun setCountdown(id: String, seconds: Int): BridgeResult<PlugState> =
        call { api, auth -> api.countdown(auth, id, CountdownRequest(seconds.coerceIn(0, MAX_COUNTDOWN_S))) }

    suspend fun settings(id: String): BridgeResult<PlugSettings> = call { api, auth -> api.settings(auth, id) }

    suspend fun updateSettings(id: String, patch: PlugSettingsPatch): BridgeResult<PlugSettings> =
        call { api, auth -> api.patchSettings(auth, id, patch) }

    suspend fun schedules(id: String): BridgeResult<List<Schedule>> = call { api, auth -> api.schedules(auth, id) }

    suspend fun createSchedule(id: String, request: ScheduleRequest): BridgeResult<Schedule> =
        call { api, auth -> api.createSchedule(auth, id, request) }

    suspend fun updateSchedule(id: String, scheduleId: Int, patch: SchedulePatch): BridgeResult<Schedule> =
        call { api, auth -> api.patchSchedule(auth, id, scheduleId, patch) }

    suspend fun deleteSchedule(id: String, scheduleId: Int): BridgeResult<Unit> =
        call { api, auth -> api.deleteSchedule(auth, id, scheduleId) }

    suspend fun energy(id: String, period: EnergyPeriod): BridgeResult<EnergySummary> =
        call { api, auth -> api.energy(auth, id, period.apiValue, period.count) }

    suspend fun power(id: String, hours: Int = 24): BridgeResult<List<PowerSample>> =
        call { api, auth -> api.power(auth, id, hours) }

    suspend fun events(id: String, limit: Int = 50): BridgeResult<List<DeviceEvent>> =
        call { api, auth -> api.events(auth, id, limit) }

    // ── Plumbing ─────────────────────────────────────────────────────

    private suspend fun <T> call(
        requireToken: Boolean = true,
        block: suspend (api: DeviceBridgeApi, auth: String) -> Response<T>
    ): BridgeResult<T> {
        val cfg = currentConfig()
        val baseUrl = normaliseBaseUrl(cfg.baseUrl)
            ?: return BridgeResult.Failure(BridgeError.InvalidUrl(cfg.baseUrl))
        if (requireToken && !cfg.hasToken) return BridgeResult.Failure(BridgeError.NoToken)

        val api = apiFor(baseUrl)
        return try {
            val response = block(api, "Bearer ${cfg.token}")
            if (response.isSuccessful) {
                @Suppress("UNCHECKED_CAST")
                val body = response.body() ?: Unit as T // 204 No Content (DELETE)
                BridgeResult.Success(body)
            } else {
                BridgeResult.Failure(BridgeError.fromHttp(response.code(), response.errorBody()?.string()))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: UnknownServiceException) {
            // OkHttp's message for a network-security-config refusal: "CLEARTEXT communication to X not permitted…"
            if (e.message?.contains("CLEARTEXT", ignoreCase = true) == true) {
                BridgeResult.Failure(BridgeError.CleartextBlocked(baseUrl.toHttpUrlOrNull()?.host ?: baseUrl))
            } else {
                BridgeResult.Failure(BridgeError.Unreachable(cfg.baseUrl, e.message))
            }
        } catch (e: IOException) {
            BridgeResult.Failure(BridgeError.Unreachable(cfg.baseUrl, e.message))
        } catch (e: Exception) {
            // Malformed JSON and the like: surface it instead of crashing the screen.
            BridgeResult.Failure(BridgeError.Http(0, e.message ?: e.javaClass.simpleName))
        }
    }

    @Synchronized
    private fun apiFor(baseUrl: String): DeviceBridgeApi {
        cachedApi?.takeIf { cachedBaseUrl == baseUrl }?.let { return it }
        return apiFactory(baseUrl).also {
            cachedApi = it
            cachedBaseUrl = baseUrl
        }
    }

    companion object {
        const val MAX_COUNTDOWN_S = 86_400

        /** Returns the URL with a trailing slash (Retrofit needs one), or null if it isn't http(s). */
        fun normaliseBaseUrl(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val withScheme = if ("://" in trimmed) trimmed else "http://$trimmed"
            val url = withScheme.toHttpUrlOrNull() ?: return null
            if (url.scheme != "http" && url.scheme != "https") return null
            val s = url.toString()
            return if (s.endsWith("/")) s else "$s/"
        }

        private val moshi: Moshi by lazy { Moshi.Builder().build() }

        // One client for the whole tool. The bridge answers in ~0.1 s on the LAN, so short
        // timeouts keep an "unreachable" state from hanging the UI for long.
        private val okHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.SECONDS)
                .build()
        }

        fun createApi(baseUrl: String): DeviceBridgeApi = Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(DeviceBridgeApi::class.java)
    }
}
