package com.hwb.aianswerer.utils

import com.hwb.aianswerer.providers.ProviderDataJson
import com.hwb.aianswerer.providers.ProviderStorage
import com.hwb.aianswerer.providers.ProviderSyncManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 从上游同步最新的模型与厂商目录（基于 deepseek-ai/deepseek-harness 生成的 provider_data.json）
 *
 * 优先从最新 GitHub Release 资产拉取，若主源暂不可用则自动回退到仓库 main 分支的内置目录文件。
 * 同步只更新目录元数据（ProviderDataJson），完整保留用户的 API Key、启用状态与单模型自定义参数。
 */
object ModelWhitelistUpdater {

    const val PRIMARY_CATALOG_URL = ProviderSyncManager.DEFAULT_SYNC_URL
    const val FALLBACK_CATALOG_URL = ProviderSyncManager.FALLBACK_SYNC_URL

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    data class CheckResult(
        val success: Boolean,
        val message: String,
        val visionCount: Int = 0,
        val excludedCount: Int = 0,
        val totalCount: Int = 0,
        val languageCount: Int = 0,
        val providerCount: Int = 0,
        val newProviderCount: Int = 0,
        val newModelCount: Int = 0
    )

    /**
     * 在线检查并更新上游 deepseek-harness 模型目录
     */
    suspend fun checkUpdate(): CheckResult = withContext(Dispatchers.IO) {
        try {
            val previousData = ProviderStorage.getProviderData()
            val remoteJson = fetchCatalogWithFallback()
            val remoteData = JsonUtil.gson.fromJson(remoteJson, ProviderDataJson::class.java)

            if (remoteData == null || remoteData.providers.isEmpty()) {
                return@withContext CheckResult(false, "解析上游模型目录失败")
            }

            ProviderStorage.saveProviderData(remoteData)
            buildCheckResult(previousData, remoteData)
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.net.UnknownHostException) {
            CheckResult(false, "网络连接失败，请检查网络")
        } catch (e: java.net.ConnectException) {
            CheckResult(false, "无法连接到 GitHub")
        } catch (e: java.net.SocketTimeoutException) {
            CheckResult(false, "连接超时，请稍后重试")
        } catch (e: Exception) {
            CheckResult(false, "检查失败: ${e.message}")
        }
    }

    /**
     * 计算目录同步统计结果（纯逻辑，便于单元测试）
     */
    internal fun buildCheckResult(
        previousData: ProviderDataJson?,
        remoteData: ProviderDataJson
    ): CheckResult {
        val previousProviderIds = previousData?.providers?.map { it.id }?.toSet() ?: emptySet()
        val previousModelsByProvider = previousData?.providers
            ?.associate { provider -> provider.id to provider.models.map { it.id }.toSet() }
            ?: emptyMap()

        val newProviderCount = remoteData.providers.count { it.id !in previousProviderIds }
        val newModelCount = remoteData.providers.sumOf { provider ->
            val prevModels = previousModelsByProvider[provider.id] ?: emptySet()
            provider.models.count { it.id !in prevModels }
        }

        val allModels = remoteData.providers.flatMap { it.models }
        val visionCount = allModels.count { model ->
            model.inputModalities?.any { it.equals("image", ignoreCase = true) } == true
        }
        val totalCount = allModels.size
        val languageCount = (totalCount - visionCount).coerceAtLeast(0)
        val sourceLabel = remoteData.source ?: "deepseek-harness"

        return CheckResult(
            success = true,
            message = "更新成功 ($sourceLabel v${remoteData.version})",
            visionCount = visionCount,
            excludedCount = 0,
            totalCount = totalCount,
            languageCount = languageCount,
            providerCount = remoteData.providers.size,
            newProviderCount = newProviderCount,
            newModelCount = newModelCount
        )
    }

    private fun fetchCatalogWithFallback(): String {
        val urls = listOf(PRIMARY_CATALOG_URL, FALLBACK_CATALOG_URL)
        var lastError: Exception? = null
        for (url in urls) {
            try {
                return fetchUrl(url)
            } catch (e: Exception) {
                lastError = e
                AppLog.w("ModelWhitelistUpdater: Failed fetching $url: ${e.message}")
            }
        }
        throw lastError ?: IOException("同步源暂时不可用，已使用本地数据")
    }

    private fun fetchUrl(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "FloatyAnswer")
            .get()
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val msg = if (response.code == 404) {
                    "同步源暂时不可用（资源未找到）"
                } else {
                    "HTTP ${response.code}"
                }
                throw IOException(msg)
            }
            return response.body?.string()?.takeIf { it.isNotBlank() }
                ?: throw IOException("响应内容为空")
        }
    }

    /**
     * 厂商配置数据类（保留用于与旧版动态配置缓存向后兼容）
     */
    data class ProviderConfig(
        val id: String,
        val name: String,
        val type: String,
        val apiHost: String
    )
}
