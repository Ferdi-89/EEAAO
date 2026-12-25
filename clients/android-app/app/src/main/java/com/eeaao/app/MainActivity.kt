package com.eeaao.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.eeaao.app.core.data.SessionState
import com.eeaao.app.core.theme.EeaaoColors
import com.eeaao.app.core.theme.EeaaoTheme
import com.eeaao.app.ui.components.AppTab
import com.eeaao.app.ui.components.FloatingBottomNav
import com.eeaao.app.ui.components.OutlinedSoftField
import com.eeaao.app.ui.screens.ai.AiStudioScreen
import com.eeaao.app.ui.screens.home.HomeScreen
import com.eeaao.app.ui.screens.hub.HubScreen
import com.eeaao.app.ui.screens.login.LoginScreen
import com.eeaao.app.ui.screens.monitor.MonitorScreen
import com.eeaao.app.ui.screens.planner.PlannerScreen
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as EeaaoApp).container
        setContent {
            val session by container.settings.sessionFlow.collectAsState(initial = SessionState())
            EeaaoTheme(themeMode = session.themeMode) {
                EeaaoRoot(container = container, session = session)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EeaaoRoot(container: AppContainer, session: SessionState) {
    val p = EeaaoColors.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(session.serverUrl, session.token) {
        container.api.baseUrl = session.serverUrl
        container.api.token = session.token
        if (session.isLoggedIn) {
            container.ws.connect(session.serverUrl, session.token)
        } else {
            container.ws.disconnect()
        }
    }

    if (!session.isLoggedIn) {
        LoginScreen(
            initialServerUrl = session.serverUrl,
            initialUsername = session.username,
            onCheckRegistration = { url -> container.api.getRegistrationStatus(url) },
            onLogin = { url, user, pass ->
                val res = container.api.login(url, user, pass)
                container.settings.saveLogin(
                    url,
                    res.subject,
                    res.accessToken,
                    res.sessionId,
                    res.displayName.ifBlank { res.subject },
                    res.role
                )
            },
            onRegister = { url, user, displayName, email, pass, confirm, invite ->
                val res = container.api.register(url, user, displayName, email, pass, confirm, invite)
                container.settings.saveLogin(
                    url,
                    res.subject,
                    res.accessToken,
                    res.sessionId,
                    res.displayName.ifBlank { res.subject },
                    res.role
                )
            }
        )
        return
    }

    var activeTab by remember { mutableStateOf(AppTab.Home) }
    var pendingApprovals by remember { mutableIntStateOf(0) }
    var showQuickAdd by remember { mutableStateOf(false) }
    val wsConnected by container.ws.connected.collectAsState()
    var recentEvents by remember { mutableStateOf<List<String>>(emptyList()) }

    LaunchedEffect(Unit) {
        container.ws.events.collect { ev ->
            recentEvents = (listOf(ev) + recentEvents).take(12)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(p.canvas)
            .statusBarsPadding()
    ) {
        when (activeTab) {
            AppTab.Home -> HomeScreen(
                container = container,
                wsConnected = wsConnected,
                recentEvents = recentEvents,
                onQuickAdd = { showQuickAdd = true },
                onPendingCount = { pendingApprovals = it },
                onNavigateAi = { activeTab = AppTab.AI },
                onNavigateMonitor = { activeTab = AppTab.Monitor },
            )
            AppTab.Planner -> PlannerScreen(container = container)
            AppTab.AI -> AiStudioScreen(
                container = container,
                onPendingCount = { pendingApprovals = it },
            )
            AppTab.Monitor -> MonitorScreen(container = container)
            AppTab.Hub -> HubScreen(
                container = container,
                session = session,
                onThemeChange = { mode -> scope.launch { container.settings.updateTheme(mode) } },
                onLogout = {
                    scope.launch {
                        container.api.logout()
                        container.settings.clearSession()
                    }
                }
            )
        }

        FloatingBottomNav(
            activeTab = activeTab,
            pendingApprovals = pendingApprovals,
            onSelect = { activeTab = it },
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }

    if (showQuickAdd) {
        var title by remember { mutableStateOf("") }
        var kind by remember { mutableStateOf("todo") }
        ModalBottomSheet(onDismissRequest = { showQuickAdd = false }, containerColor = p.surface) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Quick Capture", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("todo" to "Todo", "task" to "Task", "note" to "Note").forEach { (k, l) ->
                        FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(l) })
                    }
                }
                OutlinedSoftField(title, { title = it }, "Tulis cepat...")
                Button(
                    onClick = {
                        if (title.isBlank()) return@Button
                        scope.launch {
                            when (kind) {
                                "todo" -> container.api.createTodo(title.trim())
                                "task" -> container.api.createTask(title.trim())
                                "note" -> container.api.createNote(title.trim(), "", "quick")
                            }
                            showQuickAdd = false
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Simpan") }
                Spacer(Modifier.height(22.dp))
            }
        }
    }
}
