package com.hwb.aianswerer.mcp

import android.content.SharedPreferences
import com.google.gson.Gson
import com.hwb.aianswerer.config.ConfigStorage
import com.tencent.mmkv.MMKV
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.UUID

class McpServerStorageTokenTest {
    private val serverId = UUID.randomUUID().toString()
    private val tokenKey = "mcp_token_$serverId"
    private val mmkv = mockk<MMKV>()
    private val prefs = mockk<SharedPreferences>()
    private val editor = mockk<SharedPreferences.Editor>()
    private val plaintext = mutableMapOf<String, String>()
    private val encryptedInMemory = mutableMapOf<String, String>()
    private val encryptedOnDisk = mutableMapOf<String, String>()
    private val operations = mutableListOf<String>()
    private var encryptionAvailable = true
    private var commitSucceeds = true
    private var metadataWriteSucceeds = true
    private var rollbackSucceeds = true
    private var pendingKey = ""
    private var pendingValue: String? = null

    @Before
    fun setUp() {
        mockkObject(ConfigStorage)
        every { ConfigStorage.requireMmkv() } returns mmkv
        every { ConfigStorage.getSecurePrefs() } answers { if (encryptionAvailable) prefs else null }
        every { mmkv.decodeString(any(), any()) } answers { plaintext[firstArg()] ?: secondArg() }
        every { mmkv.encode(any(), any<String>()) } answers {
            if (metadataWriteSucceeds) plaintext[firstArg()] = secondArg()
            metadataWriteSucceeds
        }
        every { mmkv.removeValueForKey(any()) } answers {
            operations += "remove legacy"
            plaintext.remove(firstArg())
        }
        every { prefs.getString(any(), any()) } answers { encryptedInMemory[firstArg()] ?: secondArg() }
        every { prefs.edit() } returns editor
        every { editor.putString(any(), any()) } answers {
            pendingKey = firstArg()
            pendingValue = secondArg()
            editor
        }
        every { editor.remove(any()) } answers {
            pendingKey = firstArg()
            pendingValue = null
            editor
        }
        every { editor.commit() } answers {
            updateEncryptedInMemory()
            operations += "commit"
            if (commitSucceeds) {
                encryptedOnDisk.clear()
                encryptedOnDisk.putAll(encryptedInMemory)
            }
            commitSucceeds
        }
        every { editor.apply() } answers {
            if (!rollbackSucceeds) throw IllegalStateException("rollback failed")
            updateEncryptedInMemory()
        }
    }

    @After
    fun tearDown() {
        unmockkObject(ConfigStorage)
    }

    private fun updateEncryptedInMemory() {
        val value = pendingValue
        if (value == null) encryptedInMemory.remove(pendingKey) else encryptedInMemory[pendingKey] = value
    }

    private fun server(token: String = "") = McpServerConfig(
        id = serverId,
        name = "Example",
        endpoint = "https://mcp.example.test",
        authToken = token,
        tools = listOf(McpToolDefinition(name = "sample"))
    )

    private fun seedLegacyServer() {
        plaintext["mcp_servers_json"] = Gson().toJson(listOf(server()))
        plaintext[tokenKey] = "legacy token"
    }

    @Test
    fun `saving a token fails without encryption and does not save the server`() {
        encryptionAvailable = false

        assertFalse(McpServerStorage.saveServer(server("new token")))

        assertTrue(plaintext.isEmpty())
        assertTrue(McpServerStorage.getServers().isEmpty())
    }

    @Test
    fun `tokenless creation and metadata changes work while encryption is unavailable`() {
        encryptionAvailable = false
        assertTrue(McpServerStorage.saveServer(server()))
        val updated = server().copy(endpoint = "https://updated.example.test")
        assertTrue(McpServerStorage.saveServer(updated, updateToken = false))

        McpServerStorage.setServerEnabled(serverId, false)
        McpServerStorage.setToolEnabled(serverId, "sample", false)

        val loaded = McpServerStorage.getServers().single()
        assertEquals(updated.endpoint, loaded.endpoint)
        assertFalse(loaded.enabled)
        assertFalse(loaded.tools.single().enabled)
        assertEquals("", loaded.authToken)
        assertTrue(operations.isEmpty())
    }

    @Test
    fun `metadata changes cannot move an unreadable credential to a new endpoint`() {
        assertTrue(McpServerStorage.saveServer(server("original token")))
        encryptionAvailable = false
        val loaded = McpServerStorage.getServers().single()
        assertEquals("", loaded.authToken)
        val moved = loaded.copy(endpoint = "https://updated.example.test")
        assertFalse(McpServerStorage.saveServer(moved, updateToken = false))
        assertTrue(McpServerStorage.saveServer(loaded.copy(name = "Renamed"), updateToken = false))
        McpServerStorage.setServerEnabled(serverId, false)
        McpServerStorage.setToolEnabled(serverId, "sample", false)

        encryptionAvailable = true
        assertFalse(McpServerStorage.saveServer(moved, updateToken = false))
        val saved = McpServerStorage.getServers().single()
        assertEquals(server().endpoint, saved.endpoint)
        assertEquals("original token", saved.authToken)
        assertEquals("Renamed", saved.name)
        assertFalse(saved.enabled)
        assertFalse(saved.tools.single().enabled)
    }

    @Test
    fun `legacy token is hidden until the encrypted commit succeeds`() {
        seedLegacyServer()
        commitSucceeds = false
        rollbackSucceeds = false

        // SharedPreferences can expose an in-memory update even after a failed commit.
        assertEquals("", McpServerStorage.getServers().single().authToken)
        assertEquals("legacy token", encryptedInMemory[tokenKey])
        assertEquals("", McpServerStorage.getServers().single().authToken)
        assertEquals("legacy token", plaintext[tokenKey])
        assertNull(encryptedOnDisk[tokenKey])
        assertEquals(listOf("commit", "commit"), operations)

        commitSucceeds = true
        assertEquals("legacy token", McpServerStorage.getServers().single().authToken)
        assertEquals("legacy token", encryptedOnDisk[tokenKey])
        assertNull(plaintext[tokenKey])
        assertEquals(listOf("commit", "commit", "commit", "remove legacy"), operations)
    }

    @Test
    fun `failed token edit preserves the previous token and metadata`() {
        assertTrue(McpServerStorage.saveServer(server("previous token")))
        assertFalse(plaintext.values.any { "previous token" in it })

        commitSucceeds = false
        assertFalse(McpServerStorage.saveServer(server("failed token").copy(name = "Edit")))

        val loaded = McpServerStorage.getServers().single()
        assertEquals("Example", loaded.name)
        assertEquals("previous token", loaded.authToken)
        assertEquals("previous token", encryptedInMemory.values.single())
        assertEquals("previous token", encryptedOnDisk.values.single())
        assertFalse(plaintext.values.any { "failed token" in it })
    }

    @Test
    fun `failed metadata write preserves old endpoint and token and removes staged token`() {
        val original = server("previous token")
        val replacement = server("new token").copy(endpoint = "https://updated.example.test")
        assertTrue(McpServerStorage.saveServer(original))
        val previousCredentials = encryptedOnDisk.toMap()
        metadataWriteSucceeds = false

        assertFalse(McpServerStorage.saveServer(replacement))
        assertEquals(original, McpServerStorage.getServers().single())
        assertEquals(previousCredentials, encryptedOnDisk)
        assertEquals(previousCredentials, encryptedInMemory)

        metadataWriteSucceeds = true
        assertTrue(McpServerStorage.saveServer(replacement))
        assertEquals(replacement, McpServerStorage.getServers().single())
        assertEquals("new token", encryptedOnDisk.values.single())
        assertFalse(plaintext.values.any { "new token" in it })
    }

    @Test
    fun `failed metadata deletion leaves the server and its credential intact`() {
        val original = server("previous token")
        assertTrue(McpServerStorage.saveServer(original))
        metadataWriteSucceeds = false

        assertFalse(McpServerStorage.deleteServer(serverId))
        assertEquals(original, McpServerStorage.getServers().single())
        assertEquals("previous token", encryptedOnDisk.values.single())

        metadataWriteSucceeds = true
        assertTrue(McpServerStorage.deleteServer(serverId))
        assertTrue(McpServerStorage.getServers().isEmpty())
        assertTrue(encryptedOnDisk.isEmpty())
    }

    @Test
    fun `failed replacement keeps legacy credentials until the new endpoint is persisted`() {
        seedLegacyServer()
        val replacement = server("new token").copy(endpoint = "https://updated.example.test")
        metadataWriteSucceeds = false
        assertFalse(McpServerStorage.saveServer(replacement))
        assertEquals("legacy token", plaintext[tokenKey])
        assertTrue(encryptedOnDisk.isEmpty())

        metadataWriteSucceeds = true
        assertTrue(McpServerStorage.saveServer(replacement))
        assertNull(plaintext[tokenKey])
        assertEquals(replacement, McpServerStorage.getServers().single())
        assertEquals("new token", encryptedOnDisk.values.single())
    }

    @Test
    fun `an explicitly cleared encrypted token wins over an old plaintext value`() {
        seedLegacyServer()
        encryptedInMemory[tokenKey] = ""
        encryptedOnDisk[tokenKey] = ""

        assertEquals("", McpServerStorage.getServers().single().authToken)
        assertEquals("", encryptedOnDisk[tokenKey])
        assertNull(plaintext[tokenKey])
    }

    @Test
    fun `clearing a saved token decouples the server from encrypted storage`() {
        assertTrue(McpServerStorage.saveServer(server("secret token")))
        assertEquals(1, encryptedOnDisk.size)

        assertTrue(McpServerStorage.saveServer(server(""), updateToken = true))
        assertTrue(encryptedOnDisk.isEmpty())

        encryptionAvailable = false
        val moved = server("").copy(endpoint = "https://tokenless.example.test")
        assertTrue(McpServerStorage.saveServer(moved, updateToken = false))
        assertTrue(McpServerStorage.saveServer(moved.copy(name = "Updated"), updateToken = true))
        val loaded = McpServerStorage.getServers().single()
        assertEquals("https://tokenless.example.test", loaded.endpoint)
        assertEquals("Updated", loaded.name)
        assertEquals("", loaded.authToken)
    }
}
