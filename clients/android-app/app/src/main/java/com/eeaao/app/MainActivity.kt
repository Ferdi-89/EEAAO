package com.eeaao.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eeaao.app.core.data.SessionState
import com.eeaao.app.core.data.WorkspaceController
import com.eeaao.app.core.theme.EeaaoColors
import com.eeaao.app.core.theme.EeaaoTheme
import com.eeaao.app.ui.components.AppTab
import com.eeaao.app.ui.components.CompactNavigationBar
import com.eeaao.app.ui.components.OutlinedSoftField
import com.eeaao.app.ui.screens.ai.AiStudioScreen
import com.eeaao.app.ui.screens.home.HomeScreen
import com.eeaao.app.ui.screens.hub.HubScreen
import com.eeaao.app.ui.screens.login.LoginScreen
import com.eeaao.app.ui.screens.monitor.MonitorScreen
import com.eeaao.app.ui.screens.planner.PlannerScreen
import com.eeaao.app.ui.screens.planner.PlannerSection
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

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
    val controller = remember { WorkspaceController(container) }
    val uiState by controller.state.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(session.serverUrl, session.token, session.isLocalMode) {
        container.api.baseUrl = session.serverUrl
        container.api.token = session.token
        controller.bindSession(session)
        if (session.token.isNotBlank() && !session.isLocalMode) {
            container.ws.connect(session.serverUrl, session.token)
        } else {
            container.ws.disconnect()
        }
    }

    LaunchedEffect(controller) {
        controller.messages.collect { msg ->
            snackbarHostState.showSnackbar(message = msg, duration = SnackbarDuration.Short)
        }
    }

    if (!session.isLoggedIn) {
        LoginScreen(
            initialServerUrl = session.serverUrl,
            initialUsername = session.username,
            onPingHealth = { url -> container.api.pingHealth(url) },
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
            },
            onEnterLocalMode = {
                scope.launch { container.settings.enterLocalMode() }
            }
        )
        return
    }

    var activeTab by remember { mutableStateOf(AppTab.Home) }
    var plannerSection by remember { mutableStateOf(PlannerSection.Calendar) }
    var quickCaptureKind by remember { mutableStateOf<String?>(null) }
    val wsConnected by container.ws.connected.collectAsState()

    BackHandler(enabled = activeTab != AppTab.Home) {
        activeTab = AppTab.Home
    }

    Scaffold(
        containerColor = p.canvas,
        contentWindowInsets = WindowInsets.statusBars,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            CompactNavigationBar(
                activeTab = activeTab,
                pendingApprovals = uiState.pendingApprovalCount,
                onSelect = { activeTab = it }
            )
        }
    ) { innerPadding ->
        AnimatedContent(
            targetState = activeTab,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "tabTransition",
            modifier = Modifier.fillMaxSize().padding(innerPadding)
        ) { tab ->
            when (tab) {
                AppTab.Home -> HomeScreen(
                    session = session,
                    uiState = uiState,
                    wsConnected = wsConnected,
                    onRefresh = { controller.refreshAll(userInitiated = true) },
                    onQuickCapture = { quickCaptureKind = it },
                    onToggleTask = { controller.toggleTask(it) },
                    onToggleTodo = { controller.toggleTodo(it) },
                    onBumpGoal = { g, v -> controller.updateGoalValue(g, v) },
                    onDecideApproval = { id, d -> controller.decideApproval(id, d) },
                    onNavigatePlanner = { sec ->
                        plannerSection = sec
                        activeTab = AppTab.Planner
                    },
                    onNavigateAi = { activeTab = AppTab.AI },
                    onNavigateMonitor = { activeTab = AppTab.Monitor },
                    onNavigateHub = { activeTab = AppTab.Hub },
                    onReLogin = {
                        scope.launch {
                            container.api.logout()
                            container.settings.clearSession()
                        }
                    },
                )
                AppTab.Planner -> PlannerScreen(
                    container = container,
                    uiState = uiState,
                    controller = controller,
                    selectedSection = plannerSection,
                    onSelectSection = { plannerSection = it },
                    onRefresh = { controller.refreshAll(userInitiated = true) }
                )
                AppTab.AI -> AiStudioScreen(
                    container = container,
                    session = session,
                    uiState = uiState,
                    controller = controller,
                )
                AppTab.Monitor -> MonitorScreen(
                    container = container,
                    session = session,
                    uiState = uiState,
                    controller = controller,
                )
                AppTab.Hub -> HubScreen(
                    container = container,
                    session = session,
                    controller = controller,
                    onThemeChange = { mode -> scope.launch { container.settings.updateTheme(mode) } },
                    onOpenLogin = { scope.launch { container.settings.clearSession() } },
                    onLogout = {
                        scope.launch {
                            container.api.logout()
                            container.settings.clearSession()
                        }
                    }
                )
            }
        }
    }

    quickCaptureKind?.let { initialKind ->
        var kind by remember(initialKind) { mutableStateOf(initialKind) }
        var title by remember { mutableStateOf("") }
        var body by remember { mutableStateOf("") }
        var prio by remember { mutableStateOf("medium") }
        ModalBottomSheet(onDismissRequest = { quickCaptureKind = null }, containerColor = p.surface) {
            Column(
                Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Tambah Cepat", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("task" to "Tugas", "todo" to "Todo", "alarm" to "Alarm", "note" to "Catatan").forEach { (k, l) ->
                        FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(l) })
                    }
                }
                OutlinedSoftField(title, { title = it }, "Judul...")
                if (kind == "note") {
                    OutlinedSoftField(body, { body = it }, "Isi catatan...", singleLine = false)
                }
                if (kind == "task") {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("low" to "Rendah", "medium" to "Sedang", "high" to "Tinggi").forEach { (k, l) ->
                            FilterChip(selected = prio == k, onClick = { prio = k }, label = { Text(l) })
                        }
                    }
                }
                Button(
                    onClick = {
                        if (title.isBlank()) return@Button
                        when (kind) {
                            "todo" -> controller.addTodo(title.trim())
                            "task" -> controller.addTask(
                                title.trim(),
                                prio,
                                LocalDate.now().atTime(17, 0).atZone(ZoneId.systemDefault()).toInstant().toString()
                            )
                            "alarm" -> controller.addAlarm(
                                title.trim(),
                                LocalDate.now().atTime((LocalTime.now().hour + 1).coerceAtMost(23), 0)
                                    .atZone(ZoneId.systemDefault()).toInstant().toString(),
                                null
                            )
                            "note" -> controller.addNote(title.trim(), body, "cepat")
                        }
                        quickCaptureKind = null
                    },
                    enabled = title.isNotBlank(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) { Text("Simpan", fontWeight = FontWeight.SemiBold) }
                Spacer(Modifier.height(22.dp))
            }
        }
    }
}
