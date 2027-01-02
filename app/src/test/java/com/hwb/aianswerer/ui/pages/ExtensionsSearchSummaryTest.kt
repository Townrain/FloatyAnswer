package com.hwb.aianswerer.ui.pages

import com.hwb.aianswerer.api.search.WebSearchSelection
import com.hwb.aianswerer.providers.WebSearchProviderEntry
import com.hwb.aianswerer.providers.WebSearchProviders
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtensionsSearchSummaryTest {

    private fun rowsWithEnabled(
        enabledIds: Set<String>,
        missingCredentialIds: Set<String> = emptySet(),
        entries: List<WebSearchProviderEntry> = WebSearchProviders.PROVIDERS
    ): List<SearchRowModel> = entries.map { entry ->
        SearchRowModel(
            entry = entry,
            enabled = entry.id in enabledIds,
            hasCredential = entry.id !in missingCredentialIds
        )
    }

    @Test
    fun `no enabled providers shows neutral unconfigured summary`() {
        val summary = buildSearchSectionSummary(
            rows = rowsWithEnabled(emptySet()),
            globalEnabled = true,
            defaultSearchName = ""
        )

        assertEquals(0, summary.enabledCount)
        assertEquals(WebSearchProviders.PROVIDERS.size, summary.totalCount)
        assertNull(summary.effectiveDefaultId)
        assertNull(summary.defaultBadgeText)
        assertEquals("未启用", summary.headerBadgeText)
        assertEquals(SearchSectionBadgeTone.NEUTRAL, summary.headerBadgeTone)
        assertFalse(summary.defaultMissingCredential)
        assertTrue(summary.subtitle.contains("共 ${WebSearchProviders.PROVIDERS.size} 家可选"))
    }

    @Test
    fun `enabled default provider highlights default and enabled names`() {
        val summary = buildSearchSectionSummary(
            rows = rowsWithEnabled(setOf("tavily", "exa-mcp")),
            globalEnabled = true,
            defaultSearchName = "Tavily"
        )

        assertEquals(2, summary.enabledCount)
        assertEquals("tavily", summary.effectiveDefaultId)
        assertEquals("默认 · Tavily", summary.defaultBadgeText)
        assertEquals(SearchSectionBadgeTone.OK, summary.defaultBadgeTone)
        assertEquals("已启用 2/${WebSearchProviders.PROVIDERS.size}", summary.headerBadgeText)
        assertEquals(SearchSectionBadgeTone.OK, summary.headerBadgeTone)
        assertEquals("已启用：Tavily、ExaMCP · 共 ${WebSearchProviders.PROVIDERS.size} 家", summary.subtitle)
    }

    @Test
    fun `stale default name falls back to first enabled provider matching WebSearchSelection`() {
        val summary = buildSearchSectionSummary(
            rows = rowsWithEnabled(setOf("exa-mcp")),
            globalEnabled = true,
            defaultSearchName = "Tavily"
        )

        assertEquals("exa-mcp", summary.effectiveDefaultId)
        assertEquals("ExaMCP", summary.effectiveDefaultName)
        assertEquals("默认 · ExaMCP", summary.defaultBadgeText)
        assertEquals(SearchSectionBadgeTone.OK, summary.headerBadgeTone)
    }

    @Test
    fun `more than three enabled providers puts default first and summarizes count`() {
        val summary = buildSearchSectionSummary(
            rows = rowsWithEnabled(setOf("tavily", "exa-mcp", "local-google", "local-bing")),
            globalEnabled = true,
            defaultSearchName = "ExaMCP"
        )

        assertEquals("exa-mcp", summary.effectiveDefaultId)
        assertEquals("已启用：ExaMCP、Tavily 等 4 家 · 共 ${WebSearchProviders.PROVIDERS.size} 家", summary.subtitle)
    }

    @Test
    fun `global switch disabled pauses summary while preserving default label`() {
        val summary = buildSearchSectionSummary(
            rows = rowsWithEnabled(setOf("tavily")),
            globalEnabled = false,
            defaultSearchName = "Tavily"
        )

        assertEquals("tavily", summary.effectiveDefaultId)
        assertEquals("已暂停 · 1/${WebSearchProviders.PROVIDERS.size}", summary.headerBadgeText)
        assertEquals(SearchSectionBadgeTone.NEUTRAL, summary.headerBadgeTone)
        assertEquals("默认 · Tavily", summary.defaultBadgeText)
        assertEquals(SearchSectionBadgeTone.NEUTRAL, summary.defaultBadgeTone)
        assertTrue(summary.subtitle.contains("联网总开关已关闭"))
    }

    @Test
    fun `disabled sentinel clears default provider badge`() {
        val summary = buildSearchSectionSummary(
            rows = rowsWithEnabled(setOf("tavily")),
            globalEnabled = true,
            defaultSearchName = WebSearchSelection.DISABLED_PROVIDER
        )

        assertNull(summary.effectiveDefaultId)
        assertNull(summary.defaultBadgeText)
        assertEquals("已关闭 · 1/${WebSearchProviders.PROVIDERS.size}", summary.headerBadgeText)
        assertEquals(SearchSectionBadgeTone.NEUTRAL, summary.headerBadgeTone)
        assertTrue(summary.subtitle.contains("默认搜索源已关闭"))
    }

    @Test
    fun `enabled default provider missing credentials shows warning tone`() {
        val summary = buildSearchSectionSummary(
            rows = rowsWithEnabled(
                enabledIds = setOf("tavily"),
                missingCredentialIds = setOf("tavily")
            ),
            globalEnabled = true,
            defaultSearchName = "Tavily"
        )

        assertTrue(summary.defaultMissingCredential)
        assertEquals("待配置 · 1/${WebSearchProviders.PROVIDERS.size}", summary.headerBadgeText)
        assertEquals(SearchSectionBadgeTone.WARN, summary.headerBadgeTone)
        assertEquals(SearchSectionBadgeTone.WARN, summary.defaultBadgeTone)
        assertTrue(summary.subtitle.contains("Tavily 待配置凭据"))
    }
}
