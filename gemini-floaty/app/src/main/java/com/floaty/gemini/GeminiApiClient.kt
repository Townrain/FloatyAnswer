package com.floaty.gemini

import android.graphics.Bitmap
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A model the API key can use with generateContent. */
data class GeminiModel(val id: String, val displayName: String, val description: String)

/** Thrown for any failure talking to the Gemini API, with a message safe to show the user. */
class GeminiException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Sends a screenshot plus a text prompt to the Gemini `generateContent` endpoint and returns
 * the model's text answer.
 */
class GeminiApiClient(
    private val httpClient: OkHttpClient = defaultClient,
    private val baseUrl: String = BASE_URL
) {

    suspend fun analyzeImage(
        apiKey: String,
        model: String,
        prompt: String,
        image: Bitmap
    ): String {
        if (apiKey.isBlank()) throw GeminiException("No Gemini API key set. Open the app and add your key.")

        val base64Image = withContext(Dispatchers.Default) { encodeImage(image) }
        val body = buildRequestJson(prompt, base64Image).toString()
            .toRequestBody(JSON_MEDIA_TYPE)

        val modelId = normalizeModelId(model)
        if (modelId.isEmpty()) throw GeminiException("No model selected. Open the app and tap Choose model.")
        val url = "$baseUrl/models/$modelId:generateContent".toHttpUrl()
        val request = Request.Builder()
            .url(url)
            .header("x-goog-api-key", apiKey.trim())
            .header("Content-Type", "application/json")
            .post(body)
            .build()

        val responseText = execute(request)
        return withContext(Dispatchers.Default) { parseResponse(responseText) }
    }

    /** Lists every model this API key can call with generateContent, best candidates first. */
    suspend fun listModels(apiKey: String): List<GeminiModel> {
        if (apiKey.isBlank()) throw GeminiException("Enter your Gemini API key first.")
        val models = ArrayList<GeminiModel>()
        var pageToken: String? = null
        var pages = 0
        do {
            val urlBuilder = "$baseUrl/models".toHttpUrl().newBuilder()
                .addQueryParameter("pageSize", "1000")
            pageToken?.let { urlBuilder.addQueryParameter("pageToken", it) }
            val request = Request.Builder()
                .url(urlBuilder.build())
                .header("x-goog-api-key", apiKey.trim())
                .get()
                .build()
            val raw = execute(request)
            val root = try {
                JSONObject(raw)
            } catch (e: JSONException) {
                throw GeminiException("Unexpected response while listing models", e)
            }
            val array = root.optJSONArray("models") ?: JSONArray()
            for (i in 0 until array.length()) {
                val m = array.optJSONObject(i) ?: continue
                val methods = m.optJSONArray("supportedGenerationMethods") ?: continue
                var canGenerate = false
                for (j in 0 until methods.length()) {
                    if (methods.optString(j) == "generateContent") canGenerate = true
                }
                if (!canGenerate) continue
                val id = m.optString("name").removePrefix("models/")
                if (id.isEmpty() || EXCLUDED_MODEL_HINTS.any { id.contains(it) }) continue
                models.add(
                    GeminiModel(
                        id = id,
                        displayName = m.optString("displayName").ifBlank { id },
                        description = m.optString("description")
                    )
                )
            }
            pageToken = root.optString("nextPageToken").takeIf { it.isNotBlank() }
            pages++
        } while (pageToken != null && pages < 10)

        return models
            .distinctBy { it.id }
            .sortedWith(
                compareBy<GeminiModel> { familyRank(it.id) }
                    .thenByDescending { versionKey(it.id) }
                    .thenBy { it.id }
            )
    }

    private fun familyRank(id: String): Int = when {
        id.startsWith("gemini") -> 0
        id.startsWith("gemma") -> 1
        else -> 2
    }

    /** Numeric version from ids like gemini-2.5-flash or gemma-3-27b-it, for newest-first sorting. */
    private fun versionKey(id: String): Double =
        Regex("""-(\d+(?:\.\d+)?)""").find(id)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0

    private suspend fun execute(request: Request): String =
        suspendCancellableCoroutine { cont ->
            val call = httpClient.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) {
                        cont.resumeWithException(
                            GeminiException("Network error: ${e.message ?: e.javaClass.simpleName}", e)
                        )
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        val text = try {
                            res.body?.string().orEmpty()
                        } catch (e: IOException) {
                            if (cont.isActive) cont.resumeWithException(GeminiException("Failed to read response", e))
                            return
                        }
                        if (!cont.isActive) return
                        if (res.isSuccessful) {
                            cont.resume(text)
                        } else {
                            cont.resumeWithException(GeminiException(describeHttpError(res.code, text)))
                        }
                    }
                }
            })
        }

    private fun encodeImage(image: Bitmap): String {
        val scaled = downscale(image, MAX_IMAGE_DIMENSION)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        if (scaled !== image) scaled.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun downscale(source: Bitmap, maxDim: Int): Bitmap {
        val largest = maxOf(source.width, source.height)
        if (largest <= maxDim) return source
        val ratio = maxDim.toFloat() / largest
        val w = (source.width * ratio).toInt().coerceAtLeast(1)
        val h = (source.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, w, h, true)
    }

    private fun buildRequestJson(prompt: String, base64Image: String): JSONObject {
        val parts = JSONArray()
            .put(JSONObject().put("text", prompt))
            .put(
                JSONObject().put(
                    "inline_data",
                    JSONObject()
                        .put("mime_type", "image/jpeg")
                        .put("data", base64Image)
                )
            )

        return JSONObject()
            .put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", parts)
                )
            )
            .put(
                "generationConfig",
                JSONObject()
                    .put("temperature", 0.2)
                    .put("maxOutputTokens", 2048)
            )
    }

    private fun parseResponse(raw: String): String {
        val root = try {
            JSONObject(raw)
        } catch (e: JSONException) {
            throw GeminiException("Unexpected response from Gemini", e)
        }

        root.optJSONObject("promptFeedback")?.optString("blockReason")?.takeIf { it.isNotEmpty() }?.let {
            throw GeminiException("Gemini blocked the request ($it).")
        }

        val candidates = root.optJSONArray("candidates")
        if (candidates == null || candidates.length() == 0) {
            throw GeminiException("Gemini returned no answer.")
        }

        val candidate = candidates.getJSONObject(0)
        val parts = candidate.optJSONObject("content")?.optJSONArray("parts")
        val text = buildString {
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    if (part.optBoolean("thought", false)) continue
                    val t = part.optString("text")
                    if (t.isNotEmpty()) {
                        if (isNotEmpty()) append('\n')
                        append(t)
                    }
                }
            }
        }.trim()

        if (text.isNotEmpty()) return text

        val finishReason = candidate.optString("finishReason")
        throw GeminiException(
            when (finishReason) {
                "SAFETY" -> "Gemini withheld the answer for safety reasons."
                "MAX_TOKENS" -> "Gemini ran out of output tokens before answering."
                "RECITATION" -> "Gemini withheld the answer (recitation)."
                "" -> "Gemini returned an empty answer."
                else -> "Gemini returned no text (finish reason: $finishReason)."
            }
        )
    }

    private fun describeHttpError(code: Int, body: String): String {
        val apiMessage = try {
            JSONObject(body).optJSONObject("error")?.optString("message")
        } catch (e: JSONException) {
            null
        }?.takeIf { it.isNotBlank() }

        if (code == 404 || (code == 400 && apiMessage?.contains("model", ignoreCase = true) == true)) {
            return "Model not available: ${apiMessage ?: "HTTP $code"}\n\n" +
                "Open Floaty Gemini and tap \"Choose model\" to pick a model your API key can use."
        }
        val prefix = when (code) {
            400 -> "Bad request"
            401, 403 -> "API key rejected"
            429 -> "Rate limit or quota exceeded"
            in 500..599 -> "Gemini server error"
            else -> "HTTP $code"
        }
        return if (apiMessage != null) "$prefix: $apiMessage" else "$prefix (HTTP $code)"
    }

    companion object {
        /**
         * Turns what the user typed into an API model id: strips "models/", and turns a display
         * name such as "Gemini 2.5 Flash" into "gemini-2.5-flash".
         */
        fun normalizeModelId(input: String): String =
            input.trim()
                .removePrefix("models/")
                .lowercase()
                .replace(Regex("\\s+"), "-")

        private val EXCLUDED_MODEL_HINTS = listOf(
            "embedding", "aqa", "imagen", "veo", "tts", "native-audio", "-live", "image-generation"
        )

        const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val MAX_IMAGE_DIMENSION = 1600
        private const val JPEG_QUALITY = 85

        private val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .callTimeout(150, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }
    }
}
