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
 * 厂商与模型目录唯一同步管理器（替代旧版 ModelWhitelistUpdater）
 *
 * 同步策略：
 * 1. 内置兜底：首次启动或应用升级携带更新版本目录时，从 assets/provider_data.json 加载到 MMKV；
 * 2. 在线同步：优先拉取最新 GitHub Release 资产 [DEFAULT_SYNC_URL]，若不可用或版本落后于本地，
 *    自动尝试仓库 main 分支兜底源 [FALLBACK_SYNC_URL]；
 * 3. 版本防降级：严格比较 (version, generatedAt)，绝不用旧版目录覆盖本地更新的目录；
 * 4. 同步仅更新目录元数据（ProviderDataJson），完整保留用户 API Key、启用状态与单模型自定义配置。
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

    data class CatalogSyncResult(
        val success: Boolean,
        val message: String,
        val alreadyUpToDate: Boolean = false,
        val visionCount: Int = 0,
        val totalCount: Int = 0,
        val languageCount: Int = 0,
        val providerCount: Int = 0,
        val newProviderCount: Int = 0,
        val newModelCount: Int = 0
    )

    /**
     * 判断远端目录是否比本地目录更新（防止旧版 Release 覆盖新版目录）
     */
    internal fun isNewerCatalog(remote: ProviderDataJson, local: ProviderDataJson?): Boolean {
        if (local == null) return true
        return remote.version > local.version ||
            (remote.version == local.version && remote.generatedAt > local.generatedAt)
    }

    /**
     * 计算目录同步统计结果（纯逻辑，便于单元测试）
     */
    internal fun buildCatalogSyncResult(
        previousData: ProviderDataJson?,
        remoteData: ProviderDataJson,
        alreadyUpToDate: Boolean = false
    ): CatalogSyncResult {
        val previousProviderIds = previousData?.providers?.map { it.id }?.toSet() ?: emptySet()
        val previousModelsByProvider = previousData?.providers
            ?.associate { provider -> provider.id to provider.models.map { it.id }.toSet() }
            ?: emptyMap()

        val newProviderCount = if (alreadyUpToDate) 0 else remoteData.providers.count { it.id !in previousProviderIds }
        val newModelCount = if (alreadyUpToDate) 0 else remoteData.providers.sumOf { provider ->
            val prevModels = previousModelsByProvider[provider.id] ?: emptySet()
            provider.models.count { it.id !in prevModels }
        }

        val allModels = remoteData.providers.flatMap { it.models }
        val visionCount = allModels.count { model ->
            model.inputModalities?.any { it.equals("image", ignoreCase = true) } == true
        }
        val totalCount = allModels.size
        val languageCount = (totalCount - visionCount).coerceAtLeast(0)
        val statusMsg = if (alreadyUpToDate) {
            "目录已是最新 (v${remoteData.version})"
        } else {
            "目录已更新至 v${remoteData.version}"
        }

        return CatalogSyncResult(
            success = true,
            message = statusMsg,
            alreadyUpToDate = alreadyUpToDate,
            visionCount = visionCount,
            totalCount = totalCount,
            languageCount = languageCount,
            providerCount = remoteData.providers.size,
            newProviderCount = newProviderCount,
            newModelCount = newModelCount
        )
    }

    /**
     * 由「模型厂商」页面手动触发的在线目录检查与更新：
     * - 可随协程取消立即中断请求（awaitCancellable）；
     * - 严格校验版本号与生成时间，绝不降级；
     * - 若主源失败或版本落后于本地，自动尝试兜底源。
     */
    suspend fun syncCatalog(
        primaryUrl: String = DEFAULT_SYNC_URL,
        fallbackUrl: String? = FALLBACK_SYNC_URL
    ): CatalogSyncResult = withContext(Dispatchers.IO) {
        try {
            val previousData = ProviderStorage.getProviderData()
            val urls = listOfNotNull(primaryUrl, fallbackUrl?.takeIf { it != primaryUrl })
            var newestCandidate: Pair<ProviderDataJson, Pair<String?, String?>>? = null
            var lastError: Exception? = null

            for (url in urls) {
                try {
                    val fetched = fetchCatalogRaw(url)
                    if (isNewerCatalog(fetched.first, previousData)) {
                        if (newestCandidate == null || isNewerCatalog(fetched.first, newestCandidate.first)) {
                            newestCandidate = fetched
                        }
                        // 主源已拿到比本地更新的目录，无需再查兜底源
                        break
                    } else {
                        AppLog.d(
                            "ProviderSyncManager: Remote $url v${fetched.first.version} (${fetched.first.generatedAt}) " +
                                "is not newer than local v${previousData?.version} (${previousData?.generatedAt})"
                        )
                        if (newestCandidate == null) {
                            newestCandidate = fetched
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                    AppLog.w("ProviderSyncManager: Failed fetching $url: ${e.message}")
                }
            }

            val candidate = newestCandidate
                ?: throw (lastError ?: IOException("同步源暂时不可用"))

            val (remoteData, headers) = candidate
            if (!isNewerCatalog(remoteData, previousData) && previousData != null) {
                return@withContext buildCatalogSyncResult(previousData, previousData, alreadyUpToDate = true)
            }

            ProviderStorage.saveProviderData(remoteData)
            ProviderStorage.saveSyncMeta(etag = headers.first, lastModified = headers.second)
            buildCatalogSyncResult(previousData, remoteData, alreadyUpToDate = false)
        } catch (e: CancellationException) {
            throw e
        } catch (_: java.net.UnknownHostException) {
            CatalogSyncResult(false, "网络连接失败，请检查网络")
        } catch (_: java.net.ConnectException) {
            CatalogSyncResult(false, "无法连接到 GitHub")
        } catch (_: java.net.SocketTimeoutException) {
            CatalogSyncResult(false, "连接超时，请稍后重试")
        } catch (e: Exception) {
            CatalogSyncResult(false, "检查失败: ${e.message}")
        }
    }

    private suspend fun fetchCatalogRaw(url: String): Pair<ProviderDataJson, Pair<String?, String?>> {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "FloatyAnswer")
            .cacheControl(CacheControl.FORCE_NETWORK)
            .get()
            .build()
        val response = httpClient.newCall(request).awaitCancellable()
        return response.use { resp ->
            if (!resp.isSuccessful) {
                val msg = if (resp.code == 404) "同步源暂时不可用（资源未找到）" else "HTTP ${resp.code}"
                throw IOException(msg)
            }
            val body = resp.body?.string()?.takeIf { it.isNotBlank() }
                ?: throw IOException("响应内容为空")
            val parsedRaw = JsonUtil.gson.fromJson(body, ProviderDataJson::class.java)
            if (parsedRaw == null || parsedRaw.providers.isEmpty()) {
                throw IOException("解析模型目录失败")
            }
            ProviderCatalogPolicy.apply(parsedRaw) to (resp.header("ETag") to resp.header("Last-Modified"))
        }
    }

    /**
     * 执行后台同步（应该在后台线程调用）
     *
     * @param context 用于读取 assets
     * @param syncUrl 远程 JSON URL，默认使用最新 Release 的 provider_data.json
     * @param force 强制同步，忽略 ETag 缓存（但仍不降级覆盖更新版本）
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
            if (isNewerCatalog(data, existing)) {
                ProviderStorage.saveProviderData(data)
                AppLog.i("ProviderSyncManager: Loaded from assets: v${data.version}, ${data.providerCount} providers")
            }
        } catch (e: Exception) {
            AppLog.e("ProviderSyncManager: Failed to load assets/$ASSETS_FILE", e)
        }
    }

    /**
     * 从远程拉取数据，带 ETag/Last-Modified 缓存与防降级校验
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
                    val remoteRaw = try {
                        JsonUtil.gson.fromJson(body, ProviderDataJson::class.java)
                    } catch (e: Exception) {
                        return@use SyncResult.Error("JSON parse error: ${e.message}")
                    }

                    if (remoteRaw == null || remoteRaw.providers.isEmpty()) {
                        return@use SyncResult.Error("Invalid or empty provider catalog")
                    }

                    val remoteData = ProviderCatalogPolicy.apply(remoteRaw)
                    val localData = ProviderStorage.getProviderData()
                    if (!isNewerCatalog(remoteData, localData)) {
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
