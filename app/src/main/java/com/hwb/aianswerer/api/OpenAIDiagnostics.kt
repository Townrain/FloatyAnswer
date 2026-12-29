package com.hwb.aianswerer.api

import com.google.gson.JsonSyntaxException
import com.hwb.aianswerer.MyApplication
import com.hwb.aianswerer.R
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.models.ChatMessage
import com.hwb.aianswerer.models.ChatRequest
import com.hwb.aianswerer.models.ChatResponse
import com.hwb.aianswerer.utils.AppLog
import com.hwb.aianswerer.utils.JsonUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * OpenAI 兼容接口连通性与并发压测诊断实现（由 [OpenAIClient] 委托调用）。
 */
internal object OpenAIDiagnostics {

    private const val PROBE_TIMEOUT_SEC = 10L
    private const val PROBE_CALL_TIMEOUT_MS = 15_000L

    /**
     * 将完整的 chat/completions 或版本路径 URL 规范化后拼接诊断子路径（如 `/models`）。
     */
    internal fun resolveEndpointUrl(apiUrl: String, path: String = ""): String {
        val trimmed = apiUrl.trim()
        if (path.isBlank()) return trimmed
        val base = trimmed.trimEnd('/')
        val apiBase = when {
            base.matches(Regex(".*/v\\d+\\w*/.*")) ->
                Regex("(.*/v\\d+\\w*)/.*").find(base)?.groupValues?.get(1) ?: base
            base.matches(Regex(".*/v\\d+\\w*$")) -> base
            else -> base.substringBeforeLast("/")
        }
        return "$apiBase$path"
    }

    /**
     * 轻量 GET 端点探测（默认 `/models`）：复用共享 [OkHttpClient] 连接池，
     * 并禁用 HTTP/SSL 重定向，防止在携带 `Authorization` 凭据时被重定向转发。
     */
    suspend fun probeEndpoint(
        client: OkHttpClient,
        apiUrl: String,
        apiKey: String,
        path: String = "/models"
    ): Result<Long> = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        try {
            val targetUrl = resolveEndpointUrl(apiUrl, path)
            if (targetUrl.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("API URL 不能为空"))
            }
            val probeClient = client.newBuilder()
                .connectTimeout(PROBE_TIMEOUT_SEC, TimeUnit.SECONDS)
                .readTimeout(PROBE_TIMEOUT_SEC, TimeUnit.SECONDS)
                .callTimeout(PROBE_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
            val reqBuilder = Request.Builder().url(targetUrl).get()
            if (apiKey.isNotBlank()) {
                reqBuilder.addHeader("Authorization", "Bearer $apiKey")
            }
            val response = withTimeout(PROBE_CALL_TIMEOUT_MS) {
                OpenAIStreamParser.awaitCancellable(probeClient.newCall(reqBuilder.build()))
            }
            response.use { resp ->
                val ms = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                when {
                    resp.isSuccessful -> Result.success(ms)
                    resp.isRedirect -> Result.failure(Exception("HTTP ${resp.code} (重定向已拦截)"))
                    else -> Result.failure(Exception("HTTP ${resp.code}"))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(Exception(e.message ?: "未知错误"))
        }
    }

    suspend fun executeConnectionTest(
        client: OkHttpClient,
        apiUrl: String,
        apiKey: String,
        modelName: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        AppLog.enter("API", "testConnection")
        try {
            if (!AppConfig.isApiConfigValid(apiUrl, apiKey, modelName)) {
                return@withContext Result.failure(
                    Exception(MyApplication.getString(R.string.error_api_config_incomplete))
                )
            }

            val chatRequest = ChatRequest(
                model = modelName,
                messages = listOf(ChatMessage(role = "user", content = "hello")),
                temperature = AppConfig.getLlmTemperature()
            )
            val requestBody = JsonUtil.gson.toJson(chatRequest)
                .toRequestBody("application/json; charset=utf-8".toMediaType())
            val request = Request.Builder()
                .url(apiUrl)
                .apply { if (apiKey.isNotBlank()) addHeader("Authorization", "Bearer $apiKey") }
                .addHeader("Content-Type", "application/json")
                .post(requestBody)
                .build()

            val response = withTimeout(OpenAIClient.TEST_TIMEOUT_MS) {
                OpenAIStreamParser.awaitCancellable(client.newCall(request))
            }

            response.use { resp ->
                if (!resp.isSuccessful) {
                    val errorMessage = when (resp.code) {
                        401 -> R.string.error_api_key_invalid
                        403 -> R.string.error_api_forbidden
                        404 -> R.string.error_api_not_found
                        429 -> R.string.error_api_rate_limited
                        500, 502, 503 -> R.string.error_api_server_error
                        else -> null
                    }?.let { MyApplication.getString(it) }
                        ?: MyApplication.getString(
                            R.string.error_http_status_generic,
                            resp.code,
                            resp.message
                        )
                    return@withContext Result.failure(Exception(errorMessage))
                }

                val responseBody = resp.body?.string()
                if (responseBody.isNullOrBlank()) {
                    return@withContext Result.failure(
                        Exception(MyApplication.getString(R.string.error_api_empty_response))
                    )
                }

                try {
                    val chatResponse = JsonUtil.gson.fromJson(responseBody, ChatResponse::class.java)
                    if (chatResponse.choices.isEmpty()) {
                        return@withContext Result.failure(
                            Exception(MyApplication.getString(R.string.error_api_response_invalid))
                        )
                    }
                } catch (_: JsonSyntaxException) {
                    return@withContext Result.failure(
                        Exception(MyApplication.getString(R.string.error_api_response_error))
                    )
                }

                AppLog.leave("API", "testConnection", start)
                Result.success(MyApplication.getString(R.string.toast_connection_success))
            }
        } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
            AppLog.leave("API", "testConnection", start)
            Result.failure(Exception(MyApplication.getString(R.string.error_api_timeout)))
        } catch (_: java.net.UnknownHostException) {
            AppLog.leave("API", "testConnection", start)
            Result.failure(Exception(MyApplication.getString(R.string.error_api_unknown_host)))
        } catch (_: java.net.SocketTimeoutException) {
            AppLog.leave("API", "testConnection", start)
            Result.failure(Exception(MyApplication.getString(R.string.error_api_timeout)))
        } catch (_: javax.net.ssl.SSLException) {
            AppLog.leave("API", "testConnection", start)
            Result.failure(Exception(MyApplication.getString(R.string.error_api_ssl)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.leave("API", "testConnection", start)
            val unknownError = MyApplication.getString(R.string.error_unknown)
            Result.failure(
                Exception(
                    MyApplication.getString(
                        R.string.error_connection_test_failed,
                        e.message ?: unknownError
                    )
                )
            )
        }
    }

    suspend fun executeConcurrencyTest(
        client: OkHttpClient,
        apiUrl: String,
        apiKey: String,
        modelName: String,
        concurrency: Int
    ): Result<Long> = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        AppLog.enter("API", "testConcurrency concurrency=$concurrency")
        try {
            if (!AppConfig.isApiConfigValid(apiUrl, apiKey, modelName)) {
                return@withContext Result.failure(
                    Exception(MyApplication.getString(R.string.error_api_config_incomplete))
                )
            }

            val startTime = System.currentTimeMillis()
            val messages = listOf(ChatMessage(role = "user", content = "hello"))
            val n = concurrency.coerceIn(1, 20)
            val results = (1..n).map {
                async {
                    try {
                        val chatRequest = ChatRequest(
                            model = modelName,
                            messages = messages,
                            temperature = 0.3
                        )
                        val requestBody = JsonUtil.gson.toJson(chatRequest)
                            .toRequestBody("application/json; charset=utf-8".toMediaType())
                        val request = Request.Builder()
                            .url(apiUrl)
                            .apply { if (apiKey.isNotBlank()) addHeader("Authorization", "Bearer $apiKey") }
                            .addHeader("Content-Type", "application/json")
                            .post(requestBody)
                            .build()
                        withTimeout(OpenAIClient.TEST_TIMEOUT_MS) {
                            OpenAIStreamParser.awaitCancellable(client.newCall(request)).use { it.code }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        -1
                    }
                }
            }.awaitAll()

            val ok = results.count { it == 200 }
            val elapsed = System.currentTimeMillis() - startTime
            AppLog.i("API", "testConcurrency: $ok/$n ok, elapsed=${elapsed}ms")
            AppLog.leave("API", "testConcurrency", start)
            if (ok == n) {
                Result.success(elapsed)
            } else {
                Result.failure(
                    Exception("并发测试 $ok/$n 成功（配置并发数 $n），请降低最大并发数或检查 API 限流")
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.leave("API", "testConcurrency", start)
            Result.failure(e)
        }
    }
}
