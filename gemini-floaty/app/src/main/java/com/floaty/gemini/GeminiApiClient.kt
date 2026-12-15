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

        val modelId = normalizeModelId(model)
        val base64Image = withContext(Dispatchers.Default) { encodeImage(image) }
        val body = buildRequestJson(prompt, base64Image, modelId).toString()
            .toRequestBody(JSON_MEDIA_TYPE)

        val url = baseUrl.trimEnd('/').toHttpUrl().newBuilder()
            .addPathSegment("models")
            .addPathSegment("$modelId:generateContent")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("x-goog-api-key", apiKey.trim())
            .header("Content-Type", "application/json")
            .post(body)
            .build()

        val responseText = execute(request)
        return withContext(Dispatchers.Default) { parseResponse(responseText) }
    }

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

    /** Strips an optional "models/" prefix and rejects names that cannot be a safe URL path segment. */
    private fun normalizeModelId(model: String): String {
        val id = model.trim().removePrefix("models/").trim()
        if (id.isEmpty()) {
            throw GeminiException("No Gemini model set. Enter a model such as gemini-3.5-flash-lite.")
        }
        if (!MODEL_ID_PATTERN.matches(id)) {
            throw GeminiException(
                "Invalid Gemini model name. Enter a model ID such as gemini-3.5-flash-lite " +
                    "(letters, digits, '.', '_' and '-' only)."
            )
        }
        return id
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

    private fun buildRequestJson(prompt: String, base64Image: String, modelId: String): JSONObject {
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

        val generationConfig = JSONObject()
            .put("maxOutputTokens", MAX_OUTPUT_TOKENS)

        // temperature/topP/topK are deprecated for Gemini 3.x and ignored (and will be rejected
        // by later generations), so they are deliberately not sent.
        thinkingConfigFor(modelId)?.let { generationConfig.put("thinkingConfig", it) }

        return JSONObject()
            .put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", parts)
                )
            )
            .put("generationConfig", generationConfig)
    }

    /**
     * Returns a thinkingConfig only for the model families tuned here. Every other model (including
     * gemini-3.8-flash and Gemini 4 models, which reject "minimal") gets no thinkingConfig, so an
     * unknown model never receives a field it may not support.
     *
     * - gemini-3.5-flash-lite supports "MINIMAL" (and defaults to it).
     * - Gemini 2.5 Flash models use thinkingBudget; 0 disables thinking. The 2.5 series does not
     *   accept thinkingLevel.
     */
    private fun thinkingConfigFor(modelId: String): JSONObject? {
        val id = modelId.lowercase()
        return when {
            id == "gemini-3.5-flash-lite" -> JSONObject().put("thinkingLevel", "MINIMAL")
            id.startsWith("gemini-2.5-flash") && !id.contains("image") ->
                JSONObject().put("thinkingBudget", 0)
            else -> null
        }
    }

    private fun parseResponse(raw: String): String {
        try {
            return parseResponseObject(JSONObject(raw))
        } catch (e: JSONException) {
            // Any malformed response (including a non-object candidate) becomes a safe, generic error.
            throw GeminiException("Unexpected response from Gemini", e)
        }
    }

    private fun parseResponseObject(root: JSONObject): String {
        val blockReason = root.optJSONObject("promptFeedback")?.optNonEmptyString("blockReason")
        if (blockReason != null) {
            throw GeminiException("Gemini blocked the request ($blockReason).")
        }

        val candidates = root.optJSONArray("candidates")
        if (candidates == null || candidates.length() == 0) {
            throw GeminiException("Gemini returned no answer.")
        }

        // candidateCount is not set, so the API returns a single candidate; only the first is used.
        val candidate = candidates.optJSONObject(0)
            ?: throw GeminiException("Unexpected response from Gemini")

        val parts = candidate.optJSONObject("content")?.optJSONArray("parts")
        val text = buildString {
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    if (part.optBoolean("thought", false)) continue
                    val t = part.optNonEmptyString("text") ?: continue
                    if (isNotEmpty()) append('\n')
                    append(t)
                }
            }
        }.trim()

        val finishReason = candidate.optNonEmptyString("finishReason")
        val finishMessage = candidate.optNonEmptyString("finishMessage")?.trim()
        val reason = finishReason?.uppercase()

        // Only STOP (or an absent finishReason) means the text is complete. A partial answer must
        // not be presented as a finished one, so every other reason is surfaced as an error.
        if (reason == null || reason == "STOP") {
            if (text.isNotEmpty()) return text
            throw GeminiException(withFinishMessage("Gemini returned an empty answer.", finishMessage))
        }

        throw GeminiException(describeStoppedResponse(reason, finishMessage))
    }

    /** Describes a non-STOP finish reason; [reason] is upper-case. */
    private fun describeStoppedResponse(reason: String, finishMessage: String?): String {
        val explanation = when (reason) {
            "MAX_TOKENS" ->
                "Gemini ran out of output tokens and the answer was cut off (MAX_TOKENS). " +
                    "Try again, or shorten the question or screenshot."
            "SAFETY", "IMAGE_SAFETY", "IMAGE_PROHIBITED_CONTENT" ->
                "Gemini withheld the answer for safety reasons ($reason)."
            "RECITATION", "IMAGE_RECITATION" ->
                "Gemini withheld the answer because it was flagged for recitation ($reason)."
            "BLOCKLIST" ->
                "Gemini stopped before answering because the response contained a blocked term (BLOCKLIST)."
            "PROHIBITED_CONTENT" ->
                "Gemini stopped before answering because the response may contain prohibited content (PROHIBITED_CONTENT)."
            "SPII" ->
                "Gemini withheld the answer because it may contain sensitive personal information (SPII)."
            "LANGUAGE" ->
                "Gemini stopped because the answer used an unsupported language (LANGUAGE)."
            "OTHER" ->
                "Gemini stopped before finishing the answer (finish reason: OTHER)."
            else ->
                "Gemini stopped before finishing the answer (finish reason: $reason)."
        }
        return withFinishMessage(explanation, finishMessage)
    }

    private fun withFinishMessage(message: String, finishMessage: String?): String =
        if (finishMessage.isNullOrBlank()) message else "$message Details: $finishMessage"

    /** Returns a non-empty string value, or null when the key is absent, JSON null or not a string. */
    private fun JSONObject.optNonEmptyString(name: String): String? {
        if (!has(name) || isNull(name)) return null
        return (opt(name) as? String)?.takeIf { it.isNotEmpty() }
    }

    private fun describeHttpError(code: Int, body: String): String {
        val apiMessage = try {
            JSONObject(body).optJSONObject("error")?.optString("message")
        } catch (e: JSONException) {
            null
        }?.takeIf { it.isNotBlank() }

        val prefix = when (code) {
            400 -> "Bad request"
            401, 403 -> "API key rejected"
            404 -> "Model not found"
            429 -> "Rate limit or quota exceeded"
            in 500..599 -> "Gemini server error"
            else -> "HTTP $code"
        }
        return if (apiMessage != null) "$prefix: $apiMessage" else "$prefix (HTTP $code)"
    }

    companion object {
        const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val MAX_IMAGE_DIMENSION = 1600
        private const val JPEG_QUALITY = 85
        private const val MAX_OUTPUT_TOKENS = 8192
        private val MODEL_ID_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")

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
