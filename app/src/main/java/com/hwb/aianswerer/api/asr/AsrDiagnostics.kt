package com.hwb.aianswerer.api.asr

import com.hwb.aianswerer.api.OpenAIClient
import com.hwb.aianswerer.api.OpenAIStreamParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.net.UnknownServiceException
import java.util.concurrent.TimeUnit

/** Lightweight endpoint probe that never uploads audio or follows credential-bearing redirects. */
object AsrDiagnostics {

    /**
     * Validates an ASR endpoint URL for UI/config saves without leaking OkHttp types into the UI layer.
     * Returns null when valid, or a user-facing error message when invalid or blocked by cleartext policy.
     */
    fun validateEndpoint(baseUrl: String): String? {
        val trimmed = baseUrl.trim()
        if (trimmed.isEmpty()) return "请输入有效的 HTTP 或 HTTPS 转写地址"
        val endpoint = try {
            AsrEndpointResolver.resolve(trimmed)
        } catch (e: IllegalArgumentException) {
            return when {
                e.message.orEmpty().contains("credentials", ignoreCase = true) ->
                    "转写地址不得包含用户名或密码"
                else -> "请输入有效的 HTTP 或 HTTPS 转写地址"
            }
        }
        if (endpoint.scheme == "http" && !AsrEndpointResolver.isCleartextAllowedLoopback(endpoint)) {
            return "明文 HTTP 仅支持 http://127.0.0.1 或 http://localhost，远端请使用 HTTPS"
        }
        return null
    }

    suspend fun testConnectivity(
        baseUrl: String,
        apiKey: String,
        client: okhttp3.OkHttpClient = OpenAIClient.getInstance().createAsrHttpClient()
    ): Result<Long> = withContext(Dispatchers.IO) {
        val startedAt = System.nanoTime()
        try {
            val endpoint = AsrEndpointResolver.resolveConnectivityUrl(baseUrl)
            val isLoopback = AsrEndpointResolver.isLoopback(endpoint)
            if (endpoint.scheme == "http" && isLoopback && !AsrEndpointResolver.isCleartextAllowedLoopback(endpoint)) {
                return@withContext Result.failure(
                    IllegalStateException("明文 HTTP 被系统安全策略拦截，本机请使用 http://127.0.0.1 或 http://localhost")
                )
            }
            val request = Request.Builder()
                .url(endpoint)
                .get()
                .apply { apiKey.trim().takeIf { it.isNotEmpty() }?.let { addHeader("Authorization", "Bearer $it") } }
                .build()
            val probeClient = client.newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .callTimeout(10, TimeUnit.SECONDS)
                .build()

            OpenAIStreamParser.awaitCancellable(probeClient.newCall(request)).use { response ->
                when {
                    response.isSuccessful || (isLoopback && response.code == 405) -> {
                        Result.success(((System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(1L))
                    }
                    response.code == 401 || response.code == 403 ->
                        Result.failure(IllegalStateException("ASR 服务拒绝了 API Key（HTTP ${response.code}）"))
                    response.isRedirect ->
                        Result.failure(IllegalStateException("ASR 服务返回重定向，已为安全起见拒绝跟随"))
                    response.code == 404 ->
                        Result.failure(IllegalStateException("ASR 探测路径不存在（HTTP 404），若服务仅开放转写端点可直接发起监听验证"))
                    response.code == 405 ->
                        Result.failure(IllegalStateException("ASR 服务拒绝了探测方法（HTTP 405），无法验证远端鉴权"))
                    else -> Result.failure(IllegalStateException("ASR 服务探测失败（HTTP ${response.code}）"))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: UnknownServiceException) {
            val message = if (e.message.orEmpty().contains("CLEARTEXT", ignoreCase = true)) {
                "明文 HTTP 被系统安全策略拦截，远端请使用 HTTPS，本机请使用 http://127.0.0.1 或 http://localhost"
            } else {
                e.message ?: "ASR 网络连接不受支持"
            }
            Result.failure(IllegalStateException(message, e))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
