package com.eeaao.app.core.network

import com.eeaao.app.core.util.Formatters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

class EeaaoWsClient(private val http: OkHttpClient) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var ws: WebSocket? = null
    private var reconnectJob: Job? = null
    private var activeUrl: String? = null

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val events: SharedFlow<String> = _events

    fun connect(serverUrl: String, token: String) {
        if (token.isBlank()) return
        val url = Formatters.deriveWsUrl(serverUrl, token)
        if (activeUrl == url && _connected.value) return
        disconnect()
        activeUrl = url
        openSocket(url)
    }

    private fun openSocket(url: String) {
        val req = Request.Builder().url(url).build()
        ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                _connected.value = true
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                _events.tryEmit(text)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _connected.value = false
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _connected.value = false
                val target = activeUrl ?: return
                reconnectJob?.cancel()
                reconnectJob = scope.launch {
                    delay(8_000)
                    if (activeUrl == target) openSocket(target)
                }
            }
        })
    }

    fun disconnect() {
        activeUrl = null
        reconnectJob?.cancel()
        ws?.close(1000, "client disconnect")
        ws = null
        _connected.value = false
    }
}
