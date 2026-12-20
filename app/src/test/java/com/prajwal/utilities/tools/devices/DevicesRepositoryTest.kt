package com.prajwal.utilities.tools.devices

import com.prajwal.utilities.tools.devices.data.BridgeConfig
import com.prajwal.utilities.tools.devices.data.BridgeError
import com.prajwal.utilities.tools.devices.data.BridgeResult
import com.prajwal.utilities.tools.devices.data.DevicesRepository
import com.prajwal.utilities.tools.devices.data.PlugCommand
import com.prajwal.utilities.tools.devices.data.network.HealthResponse
import com.prajwal.utilities.tools.devices.data.network.PlugState
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response
import java.io.IOException
import java.net.UnknownServiceException
class DevicesRepositoryTest {

    private val plugOn = PlugState(
        id = "aquarium", name = "Aquarium light", online = true, isOn = true,
        powerW = 12.0, currentMa = 60, voltageV = 230.0, countdownS = 0
    )

    private fun error(code: Int, body: String): Response<Any> =
        Response.error(code, body.toResponseBody("application/json".toMediaType()))

    private fun repo(api: FakeApi, token: String = "secret", url: String = "http://192.168.1.15:8086") =
        DevicesRepository(flowOf(BridgeConfig(url, token))) { api }

    @Test
    fun `sends bearer token and returns the plug state`() = runBlocking {
        val api = FakeApi { Response.success(plugOn) }
        val result = repo(api).switchPlug("aquarium", PlugCommand.OFF)
        assertEquals(plugOn, result.getOrNull())
        assertEquals(listOf("switch:aquarium:off"), api.calls)
        assertEquals(listOf("Bearer secret"), api.auths)
    }

    @Test
    fun `no token fails without calling the bridge`() = runBlocking {
        val api = FakeApi { Response.success(plugOn) }
        val result = repo(api, token = "").plug("aquarium")
        assertEquals(BridgeError.NoToken, result.errorOrNull())
        assertTrue(api.calls.isEmpty())
    }

    @Test
    fun `health needs no token`() = runBlocking {
        val api = FakeApi { Response.success(HealthResponse(ok = true, version = "0.1.0")) }
        val result = repo(api, token = "").health()
        assertEquals("0.1.0", result.getOrNull()?.version)
    }

    @Test
    fun `maps 401, 404, 422 and 503 to typed errors`() = runBlocking {
        val cases = mapOf(
            401 to """{"detail":"Invalid token"}""",
            404 to """{"detail":"Unknown plug 'x'"}""",
            422 to """{"detail":"time must be HH:MM"}""",
            503 to """{"detail":"Plug not responding"}"""
        )
        val results = cases.mapValues { (code, body) -> repo(FakeApi { error(code, body) }).plug("x").errorOrNull() }
        assertTrue(results[401] is BridgeError.Unauthorized)
        assertEquals("Unknown plug 'x'", (results[404] as BridgeError.NotFound).message)
        assertEquals("time must be HH:MM", results[422]!!.message)
        assertEquals("Plug offline", results[503]!!.message)
        assertTrue(results[401]!!.needsSettings)
        assertTrue(!results[503]!!.needsSettings)
    }

    @Test
    fun `network failure is unreachable, cleartext refusal is reported as such`() = runBlocking {
        val down = repo(FakeApi { throw IOException("failed to connect") }).devices().errorOrNull()
        assertTrue(down is BridgeError.Unreachable)

        val blocked = repo(FakeApi {
            throw UnknownServiceException("CLEARTEXT communication to 10.0.0.9 not permitted by network security policy")
        }, url = "http://10.0.0.9:8086").devices().errorOrNull()
        assertEquals(BridgeError.CleartextBlocked("10.0.0.9"), blocked)
    }

    @Test
    fun `delete with 204 succeeds`() = runBlocking {
        val api = FakeApi { Response.success(204, Unit) }
        val result = repo(api).deleteSchedule("aquarium", 7)
        assertTrue(result is BridgeResult.Success)
        assertEquals(listOf("deleteSchedule:7"), api.calls)
    }

    @Test
    fun `countdown is clamped to the bridge's range`() = runBlocking {
        val api = FakeApi { Response.success(plugOn) }
        repo(api).setCountdown("aquarium", 100_000)
        repo(api).setCountdown("aquarium", -5)
        assertEquals(listOf("countdown:86400", "countdown:0"), api.calls)
    }

    @Test
    fun `invalid base url fails before any call`() = runBlocking {
        val api = FakeApi { Response.success(plugOn) }
        val result = repo(api, url = "ftp://nope").plug("aquarium").errorOrNull()
        assertTrue(result is BridgeError.InvalidUrl)
        assertTrue(api.calls.isEmpty())
    }

    @Test
    fun `normalises base urls`() {
        assertEquals("http://192.168.1.15:8086/", DevicesRepository.normaliseBaseUrl("http://192.168.1.15:8086"))
        assertEquals("http://192.168.1.15:8086/", DevicesRepository.normaliseBaseUrl(" 192.168.1.15:8086/ "))
        assertEquals("https://bridge.example.ts.net/", DevicesRepository.normaliseBaseUrl("https://bridge.example.ts.net"))
        assertNull(DevicesRepository.normaliseBaseUrl(""))
        assertNull(DevicesRepository.normaliseBaseUrl("ftp://x"))
    }

    @Test
    fun `error detail parsing handles strings, FastAPI lists and junk`() {
        assertEquals("Plug offline", BridgeError.parseDetail("""{"detail":"Plug offline"}"""))
        assertEquals(
            "seconds: Input should be less than or equal to 86400",
            BridgeError.parseDetail(
                """{"detail":[{"loc":["body","seconds"],"msg":"Input should be less than or equal to 86400","type":"x"}]}"""
            )
        )
        assertEquals("Internal Server Error", BridgeError.parseDetail("Internal Server Error"))
        assertNull(BridgeError.parseDetail(""))
        assertNull(BridgeError.parseDetail("""{"other":1}"""))
    }
}
