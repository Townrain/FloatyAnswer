package com.hwb.aianswerer.api.asr

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Resolves common OpenAI-compatible chat base URLs to an audio transcription endpoint. */
internal object AsrEndpointResolver {

    fun resolve(baseUrl: String): HttpUrl {
        val parsed = baseUrl.trim().toHttpUrlOrNull()
            ?: throw IllegalArgumentException("ASR endpoint URL is invalid")
        require(parsed.scheme == "http" || parsed.scheme == "https") {
            "ASR endpoint must use HTTP or HTTPS"
        }
        require(parsed.username.isEmpty() && parsed.password.isEmpty()) {
            "ASR endpoint URL must not contain credentials"
        }

        val path = parsed.encodedPath.trimEnd('/')
        val lowerPath = path.lowercase()
        val endpointPath = when {
            lowerPath.endsWith("/audio/transcriptions") -> path
            lowerPath.endsWith("/inference") -> path
            lowerPath.endsWith("/chat/completions") ->
                path.dropLast("/chat/completions".length) + "/audio/transcriptions"
            path.isBlank() || path == "/" -> "/v1/audio/transcriptions"
            Regex("/v\\d+[a-z0-9_-]*$", RegexOption.IGNORE_CASE).containsMatchIn(path) ->
                "$path/audio/transcriptions"
            else -> "$path/audio/transcriptions"
        }

        return parsed.newBuilder()
            .encodedPath(endpointPath)
            .fragment(null)
            .build()
    }

    /** Probes a standard model-list route so remote services can validate their API key. */
    fun resolveConnectivityUrl(baseUrl: String): HttpUrl {
        val endpoint = resolve(baseUrl)
        if (isLoopback(endpoint)) return endpoint
        val path = endpoint.encodedPath
        val transcriptionSuffix = "/audio/transcriptions"
        val probePath = if (path.endsWith(transcriptionSuffix, ignoreCase = true)) {
            path.dropLast(transcriptionSuffix.length) + "/models"
        } else {
            path
        }
        return endpoint.newBuilder().encodedPath(probePath).build()
    }

    fun isLoopback(url: HttpUrl): Boolean {
        val host = url.host.lowercase().removeSuffix(".")
        if (host == "localhost" || host == "::1") return true
        val ipv4 = host.split('.')
        return ipv4.size == 4 && ipv4.all { it.toIntOrNull() in 0..255 } &&
            ipv4.first().toIntOrNull() == 127
    }

    /** Matches the exact cleartext hosts permitted by res/xml/network_security_config.xml. */
    fun isCleartextAllowedLoopback(url: HttpUrl): Boolean {
        val host = url.host.lowercase().removeSuffix(".")
        return host == "localhost" || host == "127.0.0.1"
    }
}
