package com.prajwal.utilities.tools.devices.data

import com.squareup.moshi.Moshi

/** Outcome of a device-bridge call. Failures are typed so each screen can show the right state. */
sealed class BridgeResult<out T> {
    data class Success<T>(val data: T) : BridgeResult<T>()
    data class Failure(val error: BridgeError) : BridgeResult<Nothing>()

    fun getOrNull(): T? = (this as? Success)?.data
    fun errorOrNull(): BridgeError? = (this as? Failure)?.error
}

sealed class BridgeError {
    /** Short user-facing text. */
    abstract val message: String

    /** No token saved yet: nothing was sent. */
    data object NoToken : BridgeError() {
        override val message = "Add the bridge token in Devices settings"
    }

    /** 401: the token is wrong or missing on the server side. */
    data class Unauthorized(val detail: String?) : BridgeError() {
        override val message = "Bridge rejected the token — fix it in Devices settings"
    }

    /** 404: unknown plug or schedule. */
    data class NotFound(val detail: String?) : BridgeError() {
        override val message = detail?.takeIf { it.isNotBlank() } ?: "Not found on the bridge"
    }

    /** 422: validation error; [detail] is what the bridge said. */
    data class Validation(val detail: String) : BridgeError() {
        override val message = detail
    }

    /** 503: the bridge is up but the plug doesn't answer (power or Wi-Fi). */
    data class PlugOffline(val detail: String?) : BridgeError() {
        override val message = "Plug offline"
    }

    /** No HTTP response at all: wrong URL, bridge down, or not on the LAN / Tailscale. */
    data class Unreachable(val baseUrl: String, val cause: String?) : BridgeError() {
        override val message = "Can't reach the bridge at $baseUrl"
    }

    /** Android refused plain HTTP to this host (not in network_security_config.xml). */
    data class CleartextBlocked(val host: String) : BridgeError() {
        override val message = "Plain HTTP to $host is blocked — add the host to network_security_config.xml"
    }

    data class InvalidUrl(val url: String) : BridgeError() {
        override val message = "Bridge URL \"$url\" isn't a valid http(s) URL"
    }

    data class Http(val code: Int, val detail: String?) : BridgeError() {
        override val message = "Bridge error $code" + (detail?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: "")
    }

    /** Errors that mean the settings (URL / token) need fixing rather than a retry. */
    val needsSettings: Boolean
        get() = this is NoToken || this is Unauthorized || this is InvalidUrl || this is CleartextBlocked

    companion object {
        /** Maps an HTTP error status + body to a typed error. */
        fun fromHttp(code: Int, body: String?): BridgeError {
            val detail = parseDetail(body)
            return when (code) {
                401 -> Unauthorized(detail)
                404 -> NotFound(detail)
                422 -> Validation(detail ?: "The bridge rejected the request")
                503 -> PlugOffline(detail)
                else -> Http(code, detail)
            }
        }

        /**
         * The bridge returns `{"detail": "..."}`; FastAPI's own 422s return
         * `{"detail": [{"loc": [...], "msg": "..."}]}`. Returns readable text for both.
         */
        fun parseDetail(body: String?): String? {
            if (body.isNullOrBlank()) return null
            val parsed = try {
                anyAdapter.fromJson(body)
            } catch (e: Exception) {
                null
            } ?: return body.take(200)
            val detail = (parsed as? Map<*, *>)?.get("detail") ?: return null
            return when (detail) {
                is String -> detail
                is List<*> -> detail.mapNotNull { item ->
                    if (item !is Map<*, *>) return@mapNotNull item?.toString()
                    val msg = (item["msg"] as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val field = (item["loc"] as? List<*>)
                        ?.map { it.toString().removeSuffix(".0") }
                        ?.lastOrNull { it != "body" && it != "query" && it != "path" }
                    if (field != null) "$field: $msg" else msg
                }.joinToString("; ").ifBlank { null }
                else -> detail.toString()
            }
        }

        private val anyAdapter = Moshi.Builder().build().adapter(Any::class.java)
    }
}
