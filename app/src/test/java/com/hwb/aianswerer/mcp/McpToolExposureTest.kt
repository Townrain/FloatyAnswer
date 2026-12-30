package com.hwb.aianswerer.mcp

import com.hwb.aianswerer.providers.WebSearchStorage
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class McpToolExposureTest {

    @Before
    fun setUp() {
        mockkObject(McpServerStorage)
        mockkObject(WebSearchStorage)
    }

    @After
    fun tearDown() {
        unmockkObject(McpServerStorage, WebSearchStorage)
    }

    private fun server(
        id: String,
        name: String = "Server $id",
        enabled: Boolean = true,
        tools: List<McpToolDefinition>
    ) = McpServerConfig(
        id = id,
        name = name,
        transport = McpTransport.STREAMABLE_HTTP,
        endpoint = "http://127.0.0.1:3001/mcp",
        enabled = enabled,
        tools = tools
    )

    @Test
    fun `exposes enabled MCP tools independently of WebSearchStorage global switch`() {
        every { WebSearchStorage.isSearchEnabled() } returns false
        every { McpServerStorage.getEnabledServers() } returns listOf(
            server(
                id = "math",
                tools = listOf(
                    McpToolDefinition(name = "calc", description = "Calculator", enabled = true),
                    McpToolDefinition(name = "disabled_tool", description = "Off", enabled = false)
                )
            )
        )

        val exposed = McpToolExposure.listExposedTools()
        assertEquals(1, exposed.size)
        assertEquals("mcp__calc", exposed.single().functionName)
    }

    @Test
    fun `caps exposed tool count at MAX_EXPOSED_TOOLS and tool description at MAX_TOOL_DESCRIPTION_CHARS`() {
        val manyTools = (1..80).map { i ->
            McpToolDefinition(
                name = "tool_$i",
                description = "D".repeat(2_000),
                enabled = true
            )
        }
        every { McpServerStorage.getEnabledServers() } returns listOf(server(id = "big", name = "BigServer", tools = manyTools))

        val snapshot = McpToolExposure.buildSnapshot(policyNote = "UNCERTAIN_NOTE")
        assertEquals(McpToolExposure.MAX_EXPOSED_TOOLS, snapshot.exposedTools.size)
        assertEquals(McpToolExposure.MAX_EXPOSED_TOOLS, snapshot.toolSpecs.size)
        assertEquals(McpToolExposure.MAX_EXPOSED_TOOLS, snapshot.toolMap.size)

        snapshot.toolSpecs.forEach { spec ->
            assertTrue(
                "Description length ${spec.function.description.length} exceeded cap",
                spec.function.description.length <= McpToolExposure.MAX_TOOL_DESCRIPTION_CHARS
            )
            assertTrue("Server tag should be preserved", spec.function.description.contains("BigServer"))
            assertTrue("Policy note should be preserved", spec.function.description.contains("UNCERTAIN_NOTE"))
        }
    }

    @Test
    fun `sanitizes names, disambiguates collisions, truncates over 64 chars, and avoids web_search clash`() {
        val longName = "very_long_tool_name_" + "a".repeat(80)
        every { McpServerStorage.getEnabledServers() } returns listOf(
            server(
                id = "srv_alpha",
                tools = listOf(
                    McpToolDefinition(name = "web_search", enabled = true),
                    McpToolDefinition(name = "shared_tool", enabled = true),
                    McpToolDefinition(name = "查题 工具!", enabled = true),
                    McpToolDefinition(name = "搜索 引擎!", enabled = true),
                    McpToolDefinition(name = longName, enabled = true)
                )
            ),
            server(
                id = "srv_beta",
                tools = listOf(
                    McpToolDefinition(name = "shared_tool", enabled = true)
                )
            )
        )

        val exposed = McpToolExposure.listExposedTools()
        val names = exposed.map { it.functionName }
        assertEquals("All exposed function names must be unique", names.size, names.toSet().size)

        names.forEach { fn ->
            assertNotEquals("Must never collide with reserved web_search", "web_search", fn)
            assertTrue("Function name must be <= 64 chars: $fn", fn.length <= 64)
            assertTrue("Function name must match OpenAI charset: $fn", fn.matches(Regex("^[a-zA-Z0-9_-]+$")))
        }

        // web_search MCP tool gets mcp__ prefix and never collides with built-in web_search
        assertEquals("mcp__web_search", exposed.first { it.tool.name == "web_search" }.functionName)

        // Colliding shared_tool across two servers gets disambiguated with server ids
        val alphaShared = exposed.first { it.server.id == "srv_alpha" && it.tool.name == "shared_tool" }.functionName
        val betaShared = exposed.first { it.server.id == "srv_beta" && it.tool.name == "shared_tool" }.functionName
        assertEquals("mcp__srv_alpha__shared_tool", alphaShared)
        assertEquals("mcp__srv_beta__shared_tool", betaShared)
    }

    @Test
    fun `normalizeInputSchema handles invalid JSON, non-object type, null properties, and strips schema URI`() {
        // 1) Invalid JSON -> empty object schema
        val invalid = McpToolExposure.normalizeInputSchema("not json at all")
        assertEquals("object", invalid.get("type").asString)
        assertTrue(invalid.get("properties").isJsonObject)

        // 2) Non-object JSON primitive -> empty object schema
        val primitive = McpToolExposure.normalizeInputSchema("123")
        assertEquals("object", primitive.get("type").asString)
        assertTrue(primitive.get("properties").isJsonObject)

        // 3) Strips $schema, overwrites non-"object" type ("string" / ""), repairs null/non-object properties
        val badType = McpToolExposure.normalizeInputSchema(
            """{"${'$'}schema":"https://json-schema.org/draft/2020-12/schema","type":"string","properties":null}"""
        )
        assertFalse(badType.has("\$schema"))
        assertEquals("object", badType.get("type").asString)
        assertTrue(badType.get("properties").isJsonObject)

        val emptyTypeAndArrayProps = McpToolExposure.normalizeInputSchema(
            """{"type":"","properties":[1,2,3]}"""
        )
        assertEquals("object", emptyTypeAndArrayProps.get("type").asString)
        assertTrue(emptyTypeAndArrayProps.get("properties").isJsonObject)

        // 4) Preserves valid object properties
        val valid = McpToolExposure.normalizeInputSchema(
            """{"type":"object","properties":{"q":{"type":"string"}},"required":["q"]}"""
        )
        assertEquals("object", valid.get("type").asString)
        assertTrue(valid.getAsJsonObject("properties").has("q"))
    }

    @Test
    fun `mergeRefreshedTools preserves disabled flags on existing tools and defaults new tools enabled`() {
        val existing = listOf(
            McpToolDefinition(name = "keep_off", description = "old", enabled = false),
            McpToolDefinition(name = "keep_on", description = "old", enabled = true),
            McpToolDefinition(name = "removed_tool", description = "gone", enabled = true)
        )
        val fetched = listOf(
            McpToolDefinition(name = "keep_off", description = "updated desc", enabled = true),
            McpToolDefinition(name = "keep_on", description = "updated desc", enabled = true),
            McpToolDefinition(name = "brand_new", description = "new tool", enabled = true)
        )

        val merged = McpRegistry.mergeRefreshedTools(existing, fetched)
        assertEquals(listOf("keep_off", "keep_on", "brand_new"), merged.map { it.name })
        assertFalse("Previously disabled tool must stay disabled on refresh", merged[0].enabled)
        assertEquals("updated desc", merged[0].description)
        assertTrue("Previously enabled tool stays enabled", merged[1].enabled)
        assertTrue("Newly discovered tool defaults to enabled", merged[2].enabled)
    }
}
