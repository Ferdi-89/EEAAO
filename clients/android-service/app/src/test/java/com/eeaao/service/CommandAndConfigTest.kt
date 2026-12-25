package com.eeaao.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandAndConfigTest {
    @Test
    fun parsesConfigAndBuildsWssUrl() {
        val cfg = EeaaoConfig.parse(
            """
            {
              "server_url": "https://eeaao.example.com/",
              "device_id": "pixel-1",
              "device_token": "eeaao_dev_abc.xyz",
              "telemetry_interval_minutes": 10
            }
            """.trimIndent()
        )
        assertEquals("https://eeaao.example.com", cfg.normalizedBaseUrl())
        assertEquals(15L, cfg.telemetryIntervalMinutes) // WorkManager minimum enforced
        assertEquals(
            "wss://eeaao.example.com/api/v1/ws?token=eeaao_dev_abc.xyz",
            cfg.wsUrl()
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsPlainHttpForRemoteHost() {
        EeaaoConfig.parse(
            """{"server_url":"http://eeaao.example.com","device_id":"pixel","device_token":"tok"}"""
        )
    }

    @Test
    fun parsesFmpRingEventEnvelope() {
        val event = """
            {
              "id": "e1",
              "topic": "fmp",
              "payload": {
                "data": {
                  "kind": "fmp_command",
                  "command_id": "cmd-42",
                  "command": "ring",
                  "payload": { "duration_secs": 45 }
                }
              }
            }
        """.trimIndent()
        val action = CommandHandler.parseFromEventJson(event)
        assertTrue(action is FmpAction.Ring)
        val ring = action as FmpAction.Ring
        assertEquals("cmd-42", ring.commandId)
        assertEquals(45, ring.durationSecs)
    }
}
