package com.eeaao.service

import org.json.JSONObject

sealed class FmpAction {
    data class Locate(val commandId: String) : FmpAction()
    data class Ring(val commandId: String, val durationSecs: Int) : FmpAction()
    data class LostMode(val commandId: String, val message: String) : FmpAction()
    data class ClearLostMode(val commandId: String) : FmpAction()
    data class Unknown(val commandId: String, val rawCommand: String) : FmpAction()
}

object CommandHandler {
    fun parseFromEventJson(rawJson: String): FmpAction? {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val payload = obj.optJSONObject("payload") ?: obj
        val data = payload.optJSONObject("data") ?: payload
        if (data.optString("kind") != "fmp_command") return null

        val cmdId = data.optString("command_id", "")
        val cmd = data.optString("command", "").lowercase()
        val extra = data.optJSONObject("payload") ?: JSONObject()
        return buildAction(cmdId, cmd, extra)
    }

    fun parseFromCommandRow(obj: JSONObject): FmpAction {
        val cmdId = obj.optString("id", "")
        val cmd = obj.optString("command", "").lowercase()
        val extra = obj.optJSONObject("payload") ?: JSONObject()
        return buildAction(cmdId, cmd, extra)
    }

    private fun buildAction(cmdId: String, cmd: String, extra: JSONObject): FmpAction =
        when (cmd) {
            "locate" -> FmpAction.Locate(cmdId)
            "ring" -> FmpAction.Ring(cmdId, extra.optInt("duration_secs", 30).coerceIn(5, 180))
            "lost_mode" -> FmpAction.LostMode(cmdId, extra.optString("message", "Device marked as lost"))
            "clear_lost_mode" -> FmpAction.ClearLostMode(cmdId)
            else -> FmpAction.Unknown(cmdId, cmd)
        }
}
