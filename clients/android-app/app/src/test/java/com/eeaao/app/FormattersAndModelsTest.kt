package com.eeaao.app

import com.eeaao.app.core.data.AiConfigResponse
import com.eeaao.app.core.data.ConnectionsResponse
import com.eeaao.app.core.data.LoginResponse
import com.eeaao.app.core.data.RegistrationStatusResponse
import com.eeaao.app.core.util.Formatters
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class FormattersAndModelsTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun matchesRecurringRulesAndLabels() {
        val anchor = "2026-12-25T01:30:00Z"
        assertEquals("Setiap hari", Formatters.rruleLabelId("FREQ=DAILY"))
        assertEquals("Mingguan", Formatters.rruleLabelId("FREQ=WEEKLY"))
        assertEquals("Sekali", Formatters.rruleLabelId(null))
        assertTrue(Formatters.matchesRruleOnDate(anchor, "FREQ=DAILY", LocalDate.of(2026, 12, 28)))
        assertFalse(Formatters.matchesRruleOnDate(anchor, "FREQ=DAILY", LocalDate.of(2026, 12, 20)))
        assertTrue(Formatters.matchesRruleOnDate(anchor, "FREQ=WEEKLY", LocalDate.of(2027, 1, 1)))
        assertFalse(Formatters.matchesRruleOnDate(anchor, "FREQ=WEEKLY", LocalDate.of(2026, 12, 29)))
        assertTrue(Formatters.matchesRruleOnDate(anchor, "FREQ=MONTHLY", LocalDate.of(2027, 1, 25)))
    }

    @Test
    fun formatsUptimeAndDurationCleanly() {
        assertEquals("45s", Formatters.formatUptime(45))
        assertEquals("2m 5s", Formatters.formatUptime(125))
        assertEquals("2h 1m", Formatters.formatDurationSecs(7260))
    }

    @Test
    fun derivesWssUrlAndIndonesianMonth() {
        val ws = Formatters.deriveWsUrl("https://eeaao.example.com/", "tok 123")
        assertTrue(ws.startsWith("wss://eeaao.example.com/api/v1/ws?token="))
        assertEquals("https://eeaao.example.com", Formatters.normalizeServerUrl("eeaao.example.com/"))
        assertEquals("Desember 2026", Formatters.monthLabelId(LocalDate.of(2026, 12, 25)))
    }

    @Test
    fun parsesConnectionsAndAiConfigResponses() {
        val conn = json.decodeFromString<ConnectionsResponse>(
            """{"summary":{"live_ws_count":2,"active_sessions_count":1,"active_tokens_count":3},"live_ws":[],"sessions":[],"device_tokens":[]}"""
        )
        assertEquals(2, conn.summary.liveWsCount)
        assertEquals(3, conn.summary.activeTokensCount)

        val ai = json.decodeFromString<AiConfigResponse>(
            """{"mode":"confirm_high_risk","base_url":"https://openrouter.ai/api/v1","model":"demo","has_api_key":true,"configured":true}"""
        )
        assertTrue(ai.configured)
        assertTrue(ai.hasApiKey)

        val reg = json.decodeFromString<RegistrationStatusResponse>(
            """{"enabled":true,"invite_required":true,"user_count":2}"""
        )
        assertTrue(reg.enabled)
        assertTrue(reg.inviteRequired)
        assertEquals(2, reg.userCount)

        val auth = json.decodeFromString<LoginResponse>(
            """{"access_token":"tok","subject":"budi_01","display_name":"Budi","email":"budi@example.com","role":"user","session_id":"s1","scopes":["planner:*"]}"""
        )
        assertEquals("Budi", auth.displayName)
        assertEquals("user", auth.role)
    }
}
