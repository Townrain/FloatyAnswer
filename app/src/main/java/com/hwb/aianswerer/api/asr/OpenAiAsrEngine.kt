package com.hwb.aianswerer.api.asr

import com.google.gson.JsonParser
import com.hwb.aianswerer.models.AsrEngineMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.IOException
import java.io.ByteArrayOutputStream
import java.net.UnknownServiceException
import kotlin.coroutines.resume

/** Typed HTTP failure returned by ASR engines so coordinators can halt on fatal auth errors. */
class AsrHttpException(
    val statusCode: Int,
    message: String
) : IllegalStateException(message)

/** Cloud implementation for OpenAI-compatible multipart audio transcription endpoints. */
class OpenAiAsrEngine(
    private val client: OkHttpClient,
    private val baseUrl: () -> String,
    private val apiKey: () -> String,
    private val modelName: () -> String = { "whisper-1" }
) : AsrEngine {

    override val mode: AsrEngineMode = AsrEngineMode.CLOUD_OPENAI

    override val isReady: Boolean
        get() = runCatching {
            val url = AsrEndpointResolver.resolve(baseUrl())
            val key = apiKey().trim()
            modelName().isNotBlank() && (key.isNotEmpty() || AsrEndpointResolver.isLoopback(url))
        }.getOrDefault(false)

    /** True when requests stay on the device and can be used in offline-only bank mode. */
    fun isLoopbackEndpoint(): Boolean = runCatching {
        AsrEndpointResolver.isLoopback(AsrEndpointResolver.resolve(baseUrl()))
    }.getOrDefault(false)

    override suspend fun transcribe(
        pcm16k: ShortArray,
        languageHint: String?
    ): Result<AsrResult> = withContext(Dispatchers.IO) {
        val startedAtMs = System.currentTimeMillis()
        try {
            if (pcm16k.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("音频片段为空"))
            }

            val endpoint = AsrEndpointResolver.resolve(baseUrl())
            val key = apiKey().trim()
            val model = modelName().trim()
            if (model.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("ASR 模型名称不能为空"))
            }
            if (endpoint.scheme == "http" && AsrEndpointResolver.isLoopback(endpoint) && !AsrEndpointResolver.isCleartextAllowedLoopback(endpoint)) {
                return@withContext Result.failure(
                    IOException("明文 HTTP 被系统安全策略拦截，本机回环请使用 http://127.0.0.1 或 http://localhost")
                )
            }
            if (key.isBlank() && !AsrEndpointResolver.isLoopback(endpoint)) {
                return@withContext Result.failure(IllegalStateException("远端 ASR 服务需要配置 API Key"))
            }

            val wav = PcmWavEncoder.encode(pcm16k)
            val multipart = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("model", model)
                .addFormDataPart("file", "audio.wav", wav.toRequestBody("audio/wav".toMediaType()))
                .apply {
                    languageHint?.trim()?.takeIf { it.isNotEmpty() }?.let {
                        addFormDataPart("language", it)
                    }
                }
                .build()
            val request = Request.Builder()
                .url(endpoint)
                .apply { if (key.isNotEmpty()) addHeader("Authorization", "Bearer $key") }
                .post(multipart)
                .build()
            val safeClient = client.newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .build()

            executeBoundedTranscription(safeClient.newCall(request), startedAtMs)
        } catch (e: CancellationException) {
            throw e
        } catch (e: UnknownServiceException) {
            val detail = if (e.message.orEmpty().contains("CLEARTEXT", ignoreCase = true)) {
                "明文 HTTP 被系统安全策略拦截，远端请使用 HTTPS，本机回环请使用 http://127.0.0.1 或 http://localhost"
            } else {
                e.message ?: "ASR 网络协议不受支持"
            }
            Result.failure(IOException(detail, e))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun executeBoundedTranscription(call: Call, startedAtMs: Long): Result<AsrResult> =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isActive) return
                    continuation.resume(Result.failure(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    if (!continuation.isActive) {
                        response.close()
                        return
                    }
                    val result = try {
                        response.use { resp ->
                            if (!resp.isSuccessful) {
                                if (resp.isRedirect) {
                                    Result.failure(
                                        AsrHttpException(
                                            resp.code,
                                            "ASR 服务返回重定向（HTTP ${resp.code}），已为安全起见拒绝跟随"
                                        )
                                    )
                                } else {
                                    val detail = extractErrorSummary(resp.body)
                                    val message = if (detail.isNullOrBlank()) {
                                        "ASR 请求失败（HTTP ${resp.code}）"
                                    } else {
                                        "ASR 请求失败（HTTP ${resp.code}）：$detail"
                                    }
                                    Result.failure(AsrHttpException(resp.code, message))
                                }
                            } else {
                                val body = resp.body
                                    ?: return@use Result.failure(IllegalStateException("ASR 响应体为空"))
                                val responseText = readBoundedUtf8(body, MAX_RESPONSE_BYTES)
                                val root = JsonParser.parseString(responseText).takeIf { it.isJsonObject }?.asJsonObject
                                    ?: return@use Result.failure(IllegalStateException("ASR 返回结果不是有效的 JSON 对象"))
                                val textElement = root.get("text")
                                if (textElement == null || textElement.isJsonNull || !textElement.isJsonPrimitive ||
                                    !textElement.asJsonPrimitive.isString
                                ) {
                                    return@use Result.failure(IllegalStateException("ASR 返回结果缺少 text 字段"))
                                }
                                val text = textElement.asString.trim()
                                val language = root.get("language")
                                    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                                    ?.asString
                                    ?.trim()
                                    ?.takeIf { it.isNotEmpty() }
                                // Empty speech is a normal Whisper result for silence or noise.
                                Result.success(
                                    AsrResult(
                                        text = text,
                                        language = language,
                                        latencyMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(1L),
                                        engineMode = mode
                                    )
                                )
                            }
                        }
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                    if (continuation.isActive) {
                        continuation.resume(result)
                    }
                }
            })
        }

    private fun readBoundedUtf8(body: okhttp3.ResponseBody, maxBytes: Long): String {
        val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
        val output = ByteArrayOutputStream(minOf(maxBytes, 8_192L).toInt())
        val input = body.byteStream()
        val chunk = ByteArray(8_192)
        var total = 0L
        while (true) {
            val remainingWithSentinel = (maxBytes - total + 1L).coerceAtLeast(1L)
            val count = input.read(chunk, 0, minOf(chunk.size.toLong(), remainingWithSentinel).toInt())
            if (count < 0) break
            total += count
            if (total > maxBytes) throw IOException("ASR 响应体超过限制（exceeds $maxBytes bytes）")
            output.write(chunk, 0, count)
        }
        return output.toString(charset.name())
    }

    private fun extractErrorSummary(body: okhttp3.ResponseBody?): String? {
        if (body == null) return null
        val raw = runCatching { readBoundedUtf8(body, MAX_ERROR_BYTES) }.getOrNull()?.trim() ?: return null
        if (raw.isEmpty()) return null
        val parsedMessage = runCatching {
            val obj = JsonParser.parseString(raw).takeIf { it.isJsonObject }?.asJsonObject
            val errorElem = obj?.get("error")
            when {
                errorElem != null && errorElem.isJsonObject -> errorElem.asJsonObject.get("message")
                    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
                errorElem != null && errorElem.isJsonPrimitive && errorElem.asJsonPrimitive.isString ->
                    errorElem.asString
                else -> obj?.get("message")
                    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
            }
        }.getOrNull()
        val compact = (parsedMessage ?: raw)
            .replace(Regex("\\s+"), " ")
            .trim()
        return compact.take(MAX_ERROR_SUMMARY_CHARS).takeIf { it.isNotEmpty() }
    }

    override fun release() = Unit

    private companion object {
        const val MAX_RESPONSE_BYTES = 256L * 1024L
        const val MAX_ERROR_BYTES = 4L * 1024L
        const val MAX_ERROR_SUMMARY_CHARS = 200
    }
}
