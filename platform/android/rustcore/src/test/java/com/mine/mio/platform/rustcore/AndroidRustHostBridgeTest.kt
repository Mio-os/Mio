package com.mine.mio.platform.rustcore

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AndroidRustHostBridgeTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `workenv capabilities and browser availability dispatch return structured JSON`() {
        val bridge = AndroidRustHostBridge(
            workenvCapsProvider = { listOf("workenv.proot") },
        )

        val capsResp = json.parseToJsonElement(bridge.dispatch("workenv", "capabilities", "{}")).jsonObject
        assertTrue(capsResp["ok"]!!.jsonPrimitive.boolean)
        val caps = capsResp["data"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("workenv.proot"), caps)

        val browserAvail = json.parseToJsonElement(bridge.dispatch("browser", "available", "{}")).jsonObject
        assertTrue(browserAvail["ok"]!!.jsonPrimitive.boolean)
        assertFalse(browserAvail["data"]!!.jsonPrimitive.boolean)

        val devCaps = json.parseToJsonElement(bridge.dispatch("device", "capabilities", "{}")).jsonObject
        assertTrue(devCaps["ok"]!!.jsonPrimitive.boolean)
        assertEquals("Android", devCaps["data"]!!.jsonObject["platformName"]!!.jsonPrimitive.content)
        assertTrue(devCaps["data"]!!.jsonObject["headless"]!!.jsonPrimitive.boolean)

        val unknown = json.parseToJsonElement(bridge.dispatch("unknown", "op", "{}")).jsonObject
        assertFalse(unknown["ok"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun `keystore encrypt_field and decrypt_field delegate to shared field cipher`() {
        val stubCipher = object : AndroidFieldCipher {
            override fun encrypt(plain: String): String = "enc:v1:${plain.reversed()}"
            override fun decrypt(stored: String): String = stored.removePrefix("enc:v1:").reversed()
        }
        val bridge = AndroidRustHostBridge(fieldCipher = stubCipher)

        val encResp = json.parseToJsonElement(
            bridge.dispatch("keystore", "encrypt_field", """{"plain":"sk-shared-key"}"""),
        ).jsonObject
        assertTrue(encResp["ok"]!!.jsonPrimitive.boolean)
        val cipherText = encResp["data"]!!.jsonPrimitive.content
        assertTrue(cipherText.startsWith("enc:v1:"))

        val decResp = json.parseToJsonElement(
            bridge.dispatch("keystore", "decrypt_field", """{"stored":"$cipherText"}"""),
        ).jsonObject
        assertTrue(decResp["ok"]!!.jsonPrimitive.boolean)
        assertEquals("sk-shared-key", decResp["data"]!!.jsonPrimitive.content)
    }
}
