package com.hwb.aianswerer.providers

import android.content.Context
import com.hwb.aianswerer.utils.AppLog
import com.hwb.aianswerer.utils.JsonUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 厂商数据同步管理
 *
 * 同步流程：
 * 1. 首次启动或应用更新携带更新版本目录 → 从 assets/provider_data.json 加载到 MMKV
 * 2. 后续启动 → fetch 远程 JSON（带 ETag/If-Modified-Since）
 *    - 304 Not Modified → 跳过
 *    - 200 OK → 解析 JSON → 比较版本号与生成时间 → upsert 到 MMKV
 *    - 主地址失败 → 回退到仓库 main 分支 assets/provider_data.json
 *    - 网络失败 → 使用本地数据
 *
 * 数据来源：deepseek-ai/deepseek-harness（@earendil-works/pi-ai + DeepSeek 官方目录 + 国内常用预设）
 * 同步只覆盖厂商 metadata，保留用户 apiKey / enabled / 单模型自定义配置
 */
object ProviderSyncManager {

    private const val ASSETS_FILE = "provider_data.json"

    // 默认远程 URL — 最新 GitHub Release 附带的 provider_data.json
    const val DEFAULT_SYNC_URL =
        "https://github.com/Townrain/FloatyAnswer/releases/latest/download/provider_data.json"

    // 兜底远程 URL — main 分支最新同步的 provider_data.json
    const val FALLBACK_SYNC_URL =
        "https://raw.githubusercontent.com/Townrain/FloatyAnswer/main/app/src/main/assets/provider_data.json"

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    sealed class SyncResult {
        data class Updated(
            val version: Int, val providerCount: Int,
            val modelCount: Int, val source: String? = null
        ) : SyncResult()
        object UpToDate : SyncResult()
        data class Error(val message: String) : SyncResult()
    }

    /**
     * 执行同步（应该在后台线程调用）
     *
     * @param context 用于读取 assets
     * @param syncUrl 远程 JSON URL，默认使用最新 Release 的 provider_data.json
     * @param force 强制同步，忽略 ETag 缓存
     */
    suspend fun sync(
        context: Context,
        syncUrl: String = DEFAULT_SYNC_URL,
        force: Boolean = false
    ): SyncResult = withContext(Dispatchers.IO) {
        // 确保本地有最新内置兜底数据
        ensureLocalData(context)

        try {
            val primaryResult = fetchRemoteData(syncUrl, force)
            if (primaryResult is SyncResult.Error && syncUrl == DEFAULT_SYNC_URL) {
                AppLog.w("ProviderSyncManager: Primary sync failed (${primaryResult.message}), falling back to raw main catalog")
                fetchRemoteData(FALLBACK_SYNC_URL, force)
            } else {
                primaryResult
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (syncUrl == DEFAULT_SYNC_URL) {
                try {
                    AppLog.w("ProviderSyncManager: Primary sync exception (${e.message}), trying fallback URL")
                    return@withContext fetchRemoteData(FALLBACK_SYNC_URL, force)
                } catch (fallbackEx: CancellationException) {
                    throw fallbackEx
                } catch (fallbackEx: Exception) {
                    AppLog.w("ProviderSyncManager: Fallback sync failed: ${fallbackEx.message}")
                }
            }
            AppLog.w("ProviderSyncManager: Remote sync failed, using local data: ${e.message}")
            SyncResult.Error(e.message ?: "Unknown error")
        }
    }

    /**
     * 确保本地有数据（首次启动或安装包携带更新版本目录时从 assets 加载）
     */
    private fun ensureLocalData(context: Context) {
        try {
            val json = context.assets.open(ASSETS_FILE).bufferedReader().use { it.readText() }
            val data = JsonUtil.gson.fromJson(json, ProviderDataJson::class.java) ?: return
            val existing = ProviderStorage.getProviderData()
            val shouldLoad = existing == null ||
                data.version > existing.version ||
                (data.version == existing.version && data.generatedAt > existing.generatedAt)
            if (shouldLoad) {
                ProviderStorage.saveProviderData(data)
                AppLog.i("ProviderSyncManager: Loaded from assets: v${data.version}, ${data.providerCount} providers")
            }
        } catch (e: Exception) {
            AppLog.e("ProviderSyncManager: Failed to load assets/$ASSETS_FILE", e)
        }
    }

    /**
     * 从远程拉取数据，带 ETag/Last-Modified 缓存
     */
    private suspend fun fetchRemoteData(url: String, force: Boolean): SyncResult {
        val requestBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", "FloatyAnswer")
            .get()

        if (!force) {
            val etag = ProviderStorage.getSyncEtag()
            val lastModified = ProviderStorage.getSyncLastModified()
            if (etag != null) requestBuilder.addHeader("If-None-Match", etag)
            if (lastModified != null) requestBuilder.addHeader("If-Modified-Since", lastModified)
        } else {
            requestBuilder.cacheControl(CacheControl.FORCE_NETWORK)
        }

        val request = requestBuilder.build()
        val response = httpClient.newCall(request).awaitCancellable()

        return response.use { resp ->
            when (resp.code) {
                304 -> {
                    AppLog.d("ProviderSyncManager: Remote data not modified (304)")
                    SyncResult.UpToDate
                }
                200 -> {
                    val body = resp.body?.string() ?: return@use SyncResult.Error("Empty response body")
                    val remoteData = try {
                        JsonUtil.gson.fromJson(body, ProviderDataJson::class.java)
                    } catch (e: Exception) {
                        return@use SyncResult.Error("JSON parse error: ${e.message}")
                    }

                    if (remoteData == null || remoteData.providers.isEmpty()) {
                        return@use SyncResult.Error("Invalid or empty provider catalog")
                    }

                    val localData = ProviderStorage.getProviderData()
                    val isNewer = localData == null ||
                        remoteData.version > localData.version ||
                        (remoteData.version == localData.version && remoteData.generatedAt > localData.generatedAt)
                    if (!isNewer && !force) {
                        AppLog.d("ProviderSyncManager: Local v${localData?.version} (${localData?.generatedAt}) >= remote v${remoteData.version} (${remoteData.generatedAt}), skipping")
                        return@use SyncResult.UpToDate
                    }

                    // 合并：保留用户配置
                    mergeAndSave(remoteData)

                    // 保存同步元数据
                    ProviderStorage.saveSyncMeta(
                        etag = resp.header("ETag"),
                        lastModified = resp.header("Last-Modified")
                    )

                    AppLog.i("ProviderSyncManager: Synced: v${remoteData.version}, ${remoteData.providerCount} providers, ${remoteData.modelCount} models, source=${remoteData.source ?: "unknown"}")
                    SyncResult.Updated(remoteData.version, remoteData.providerCount, remoteData.modelCount, remoteData.source)
                }
                else -> SyncResult.Error("HTTP ${resp.code}: ${resp.message}")
            }
        }
    }

    /**
     * 合并远程数据到本地，保留用户配置
     */
    private fun mergeAndSave(remoteData: ProviderDataJson) {
        ProviderStorage.saveProviderData(remoteData)
        // 用户的 apiKey/enabled/customApiHost 存在单独的 key 中，不会被覆盖
    }
}

/**
 * OkHttp Call → 可取消的挂起函数
 * 复用 OpenAIClient 的模式
 */
private suspend fun Call.awaitCancellable(): Response =
    suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!cont.isCancelled) {
                    cont.resumeWithException(e)
                }
            }
            override fun onResponse(call: Call, response: Response) {
                if (!cont.isCancelled) {
                    cont.resume(response)
                } else {
                    response.close()
                }
            }
        })
    }
