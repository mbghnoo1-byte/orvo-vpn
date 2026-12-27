package com.orvo.vpn

import android.Manifest
import android.content.pm.PackageManager
import android.net.TrafficStats
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.orvo.vpn.data.ProviderStatus
import com.orvo.vpn.data.ServerRepository
import com.orvo.vpn.data.cache.AppStore
import com.orvo.vpn.domain.AppSettings
import com.orvo.vpn.domain.OvpnConfig
import com.orvo.vpn.domain.OvpnImport
import com.orvo.vpn.domain.PreferredProtocol
import com.orvo.vpn.domain.Server
import com.orvo.vpn.domain.asEnglishDigits
import com.orvo.vpn.domain.autoRankScore
import com.orvo.vpn.domain.countryNameArabic
import com.orvo.vpn.ui.theme.OrvoColors
import com.orvo.vpn.ui.theme.OrvoTheme
import com.orvo.vpn.vpn.OpenVpnController
import com.tim.basevpn.state.ConnectionState
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(5, 11, 20)
        window.navigationBarColor = android.graphics.Color.rgb(5, 11, 20)
        setContent { OrvoApp() }
    }
}

private enum class AppScreen(val title: String) {
    HOME("الرئيسية"),
    SERVERS("الدول والسيرفرات"),
    SETTINGS("الإعدادات")
}

@Composable
private fun OrvoApp() {
    val context = LocalContext.current
    val store = remember { AppStore(context) }
    val repository = remember { ServerRepository(store) }
    val settingsValue by store.settings.collectAsState(initial = null)
    val settings = settingsValue ?: AppSettings()
    val cached by store.cachedServers.collectAsState(initial = emptyList())
    val servers = remember { mutableStateListOf<Server>() }
    var sourceStatuses by remember { mutableStateOf(emptyList<ProviderStatus>()) }
    var refreshedAt by remember { mutableLongStateOf(0L) }
    var refreshing by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Server?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var screen by remember { mutableStateOf(AppScreen.HOME) }
    val controller = remember { OpenVpnController(context) }
    val connectionState by controller.state.collectAsState()
    val scope = rememberCoroutineScope()
    val refreshNow: () -> Unit = {
        scope.launch {
            refresh(repository, settings, servers, { sourceStatuses = it }, { refreshedAt = it }) {
                refreshing = it
            }
        }
    }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result -> controller.onPermissionResult(result.resultCode == android.app.Activity.RESULT_OK) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    LaunchedEffect(settingsValue != null) {
        if (settingsValue != null) refresh(repository, settings, servers, { sourceStatuses = it }, { refreshedAt = it }) {
            refreshing = it
        }
    }
    LaunchedEffect(cached) {
        if (servers.isEmpty() && cached.isNotEmpty()) {
            servers.addAll(cached)
            selected = cached.firstOrNull()
        }
    }
    LaunchedEffect(servers.map(Server::id)) {
        if (selected?.id !in servers.map(Server::id)) selected = servers.firstOrNull()
    }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: error("تعذر قراءة الملف")
                OvpnConfig.parse(text)
                val name = queryDisplayName(context, uri)
                scope.launch {
                    val current = store.readSettings()
                    store.saveSettings(current.copy(localImports = current.localImports + OvpnImport(
                        id = "local-${System.currentTimeMillis()}",
                        name = name,
                        config = text
                    )))
                }
            }.onFailure { errorMessage = it.message ?: "ملف OpenVPN غير صالح" }
        }
    }

    OrvoTheme {
        androidx.compose.runtime.CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Scaffold(
                containerColor = OrvoColors.Background,
                contentWindowInsets = WindowInsets.statusBars,
                bottomBar = {
                    NavigationBar(
                        containerColor = OrvoColors.Surface,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        AppScreen.entries.forEach { item ->
                            NavigationBarItem(
                                selected = screen == item,
                                onClick = { screen = item },
                                icon = {
                                    when (item) {
                                        AppScreen.HOME -> Icon(Icons.Default.PowerSettingsNew, null)
                                        AppScreen.SERVERS -> Icon(Icons.Default.Search, null)
                                        AppScreen.SETTINGS -> Icon(Icons.Default.Settings, null)
                                    }
                                },
                                label = { Text(item.title) }
                            )
                        }
                    }
                }
            ) { padding ->
                Column(Modifier.fillMaxSize().padding(padding)) {
                    when (screen) {
                        AppScreen.HOME -> HomeScreen(
                            state = connectionState,
                            server = selected ?: servers.firstOrNull(),
                            error = errorMessage,
                            onDismissError = { errorMessage = null },
                            onRefresh = refreshNow,
                            refreshing = refreshing,
                            onSettings = { screen = AppScreen.SETTINGS },
                            onChooseServer = { screen = AppScreen.SERVERS },
                            onTryAnother = {
                                errorMessage = null
                                controller.tryAnother { vpnPermissionLauncher.launch(it) }
                            },
                            onPower = {
                                if (connectionState == ConnectionState.CONNECTED ||
                                    connectionState == ConnectionState.CONNECTING
                                ) {
                                    controller.disconnect()
                                } else if (connectionState != ConnectionState.DISCONNECTING) {
                                    val ranked = servers.sortedByDescending { it.autoRankScore(settings.preferredProtocol) }
                                    val current = selected ?: ranked.firstOrNull()
                                    val available = if (settings.autoBest) ranked else {
                                        listOfNotNull(current) + ranked.filterNot { it.id == current?.id }
                                    }
                                    val withCredentials = available.map { server ->
                                        val user = settings.defaultUsername.ifBlank { server.username }
                                        val password = settings.defaultPassword.ifBlank { server.password }
                                        server.copy(config = OvpnConfig.parse(server.config, user, password).config)
                                    }
                                    controller.connect(
                                        withCredentials,
                                        settings.disallowedApplications.toSet(),
                                        autoFailover = settings.autoBest,
                                        onPermissionRequired = { vpnPermissionLauncher.launch(it) }
                                    ) { errorMessage = it }
                                }
                            }
                        )
                        AppScreen.SERVERS -> ServersScreen(
                            servers = servers,
                            settings = settings,
                            selected = selected,
                            statuses = sourceStatuses,
                            refreshedAt = refreshedAt,
                            refreshing = refreshing,
                            onRefresh = refreshNow,
                            onSelect = { selected = it; screen = AppScreen.HOME }
                        )
                        AppScreen.SETTINGS -> SettingsScreen(
                            settings = settings,
                            store = store,
                            repository = repository,
                            onImport = { launcher.launch(arrayOf("application/x-openvpn-profile", "application/octet-stream", "text/plain")) },
                            onError = { errorMessage = it },
                            onRefresh = refreshNow,
                            onClearCache = {
                                scope.launch {
                                    repository.clearCache()
                                    servers.clear()
                                    selected = null
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

private suspend fun refresh(
    repository: ServerRepository,
    settings: AppSettings,
    servers: MutableList<Server>,
    status: (List<ProviderStatus>) -> Unit,
    updated: (Long) -> Unit,
    loading: (Boolean) -> Unit
) {
    loading(true)
    try {
        val result = repository.refresh(settings)
        servers.clear()
        servers.addAll(result.servers)
        status(result.statuses)
        updated(result.updatedAt)
    } finally {
        loading(false)
    }
}

@Composable
private fun HomeScreen(
    state: ConnectionState,
    server: Server?,
    error: String?,
    onDismissError: () -> Unit,
    onRefresh: () -> Unit,
    refreshing: Boolean,
    onSettings: () -> Unit,
    onChooseServer: () -> Unit,
    onTryAnother: () -> Unit,
    onPower: () -> Unit
) {
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var connectedAt by remember { mutableLongStateOf(0L) }
    var lastRx by remember { mutableLongStateOf(-1L) }
    var lastTx by remember { mutableLongStateOf(-1L) }
    var sessionBaseRx by remember { mutableLongStateOf(0L) }
    var sessionBaseTx by remember { mutableLongStateOf(0L) }
    var rxRate by remember { mutableLongStateOf(0L) }
    var txRate by remember { mutableLongStateOf(0L) }
    var rxTotal by remember { mutableLongStateOf(0L) }
    var txTotal by remember { mutableLongStateOf(0L) }

    LaunchedEffect(state) {
        if (state == ConnectionState.CONNECTED) {
            val startWallTime = context.getSharedPreferences(
                OpenVpnController.NOTIFICATION_PREFS,
                android.content.Context.MODE_MULTI_PROCESS
            ).getLong("connected_at", System.currentTimeMillis())
            connectedAt = SystemClock.elapsedRealtime() - (System.currentTimeMillis() - startWallTime).coerceAtLeast(0)
            lastRx = TrafficStats.getUidRxBytes(android.os.Process.myUid()).coerceAtLeast(0)
            lastTx = TrafficStats.getUidTxBytes(android.os.Process.myUid()).coerceAtLeast(0)
            sessionBaseRx = lastRx
            sessionBaseTx = lastTx
            rxTotal = 0
            txTotal = 0
        } else if (state == ConnectionState.DISCONNECTED) {
            connectedAt = 0
        }
    }
    LaunchedEffect(state) {
        while (state == ConnectionState.CONNECTED) {
            delay(1_000)
            now = SystemClock.elapsedRealtime()
            val rx = TrafficStats.getUidRxBytes(android.os.Process.myUid()).coerceAtLeast(0)
            val tx = TrafficStats.getUidTxBytes(android.os.Process.myUid()).coerceAtLeast(0)
            if (lastRx >= 0 && lastTx >= 0) {
                rxRate = (rx - lastRx).coerceAtLeast(0)
                txRate = (tx - lastTx).coerceAtLeast(0)
            }
            lastRx = rx
            lastTx = tx
            rxTotal = (rx - sessionBaseRx).coerceAtLeast(0)
            txTotal = (tx - sessionBaseTx).coerceAtLeast(0)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("أوريفو VPN", fontSize = 23.sp, fontWeight = FontWeight.Bold, color = OrvoColors.Text)
                Text("اتصال آمن وبسيط", fontSize = 12.sp, color = OrvoColors.SecondaryText)
            }
            IconButton(onClick = onRefresh, enabled = !refreshing) {
                if (refreshing) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Icon(Icons.Default.Refresh, "تحديث السيرفرات", tint = OrvoColors.SecondaryText)
            }
            IconButton(onClick = onSettings) {
                Icon(Icons.Default.Settings, "الإعدادات", tint = OrvoColors.SecondaryText)
            }
        }
        Spacer(Modifier.height(8.dp))
        PowerButton(state = state, onClick = onPower)
        Spacer(Modifier.height(14.dp))
        Text(
            statusLabel(state),
            color = statusColor(state),
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(18.dp))
        ServerPill(server, onChooseServer)
        Spacer(Modifier.height(14.dp))
        Card(
            colors = CardDefaults.cardColors(containerColor = OrvoColors.Surface),
            border = BorderStroke(1.dp, OrvoColors.Border),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("تفاصيل الاتصال", color = OrvoColors.Text, fontWeight = FontWeight.SemiBold)
                    Text(if (state == ConnectionState.CONNECTED) {
                        formatDuration((now - connectedAt).coerceAtLeast(0) / 1_000)
                    } else "00:00:00", color = OrvoColors.Glow, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = OrvoColors.Border)
                Spacer(Modifier.height(10.dp))
                MetricRow("التنزيل", "${formatRate(rxRate)}/s  ·  ${formatBytes(rxTotal)}")
                MetricRow("الرفع", "${formatRate(txRate)}/s  ·  ${formatBytes(txTotal)}")
                MetricRow("السيرفر", server?.host ?: "—")
                MetricRow("المصدر", server?.sourceLabel ?: "—")
                MetricRow("البروتوكول", server?.protocol ?: "—")
            }
        }
        if (!error.isNullOrBlank()) {
            Spacer(Modifier.height(12.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF2A1524)),
                border = BorderStroke(1.dp, OrvoColors.Error),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(error, color = OrvoColors.Text)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = onTryAnother) { Text("تجربة سيرفر آخر", color = OrvoColors.Glow) }
                        TextButton(onClick = onDismissError) { Text("إغلاق", color = OrvoColors.SecondaryText) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PowerButton(state: ConnectionState, onClick: () -> Unit) {
    val color = statusColor(state)
    val glow = Brush.linearGradient(listOf(OrvoColors.Glow.copy(alpha = 0.24f), OrvoColors.AccentDark.copy(alpha = 0.03f)))
    val pulse by rememberInfiniteTransition(label = "vpn-pulse").animateFloat(
        initialValue = 0.94f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(1_250), RepeatMode.Reverse),
        label = "pulse"
    )
    Box(
        modifier = Modifier.size(204.dp).clip(CircleShape).background(glow).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(182.dp)) {
            drawCircle(color.copy(alpha = 0.14f), radius = size.minDimension / 2 * pulse)
            drawCircle(color, radius = size.minDimension / 2, style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx()))
            drawCircle(OrvoColors.Surface, radius = size.minDimension / 2 - 8.dp.toPx())
        }
        Icon(
            Icons.Default.PowerSettingsNew,
            contentDescription = "اتصال VPN",
            tint = if (state == ConnectionState.CONNECTED) OrvoColors.Glow else color,
            modifier = Modifier.size(68.dp)
        )
    }
}

@Composable
private fun ServerPill(server: Server?, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = OrvoColors.Surface),
        border = BorderStroke(1.dp, OrvoColors.Border),
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(server?.let { flagFor(it.countryCode) } ?: "🌐", fontSize = 24.sp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(server?.let { countryNameArabic(it.countryCode, it.country) } ?: "اختر سيرفراً", fontWeight = FontWeight.SemiBold)
                Text(server?.host ?: "اضغط لاختيار السيرفر", fontSize = 12.sp, color = OrvoColors.SecondaryText)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("${server?.protocol ?: "AUTO"} · ${server?.sourceLabel ?: ""}", color = OrvoColors.Glow, fontSize = 11.sp)
                if (server != null) Text("${server.pingMs} ms", color = OrvoColors.SecondaryText, fontSize = 11.sp)
            }
            Icon(Icons.Default.ExpandMore, null, tint = OrvoColors.SecondaryText)
        }
    }
}

@Composable
private fun MetricRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = OrvoColors.SecondaryText, fontSize = 12.sp)
        Text(value.asEnglishDigits(), color = OrvoColors.Text, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun ServersScreen(
    servers: List<Server>,
    settings: AppSettings,
    selected: Server?,
    statuses: List<ProviderStatus>,
    refreshedAt: Long,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onSelect: (Server) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var protocolFilter by remember { mutableStateOf("الكل") }
    var sourceFilter by remember { mutableStateOf("الكل") }
    var expanded by remember { mutableStateOf(setOf<String>()) }
    val filtered = servers.filter { server ->
        (query.isBlank() || server.name.contains(query, true) || server.country.contains(query, true) ||
            server.host.contains(query, true) || countryNameArabic(server.countryCode, server.country).contains(query, true)) &&
            (protocolFilter == "الكل" || server.protocol == protocolFilter) &&
            (sourceFilter == "الكل" || server.sourceLabel == sourceFilter)
    }
    val best = servers.maxByOrNull { it.autoRankScore(settings.preferredProtocol) }
    val groups = filtered.groupBy { it.countryCode.ifBlank { it.country } }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("الدول والسيرفرات", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("${servers.size} سيرفر · ${if (refreshedAt == 0L) "التخزين المحلي" else "آخر تحديث ${java.text.SimpleDateFormat("HH:mm", Locale.US).format(refreshedAt)}"}".asEnglishDigits(),
                    color = OrvoColors.SecondaryText, fontSize = 12.sp)
            }
            IconButton(onClick = onRefresh, enabled = !refreshing) {
                if (refreshing) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Icon(Icons.Default.Refresh, "تحديث")
            }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, null) },
            placeholder = { Text("ابحث عن دولة أو عنوان") },
            shape = RoundedCornerShape(14.dp)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("الكل", "UDP", "TCP").forEach { item ->
                FilterChip(selected = protocolFilter == item, onClick = { protocolFilter = item }, label = { Text(item) })
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val sources = listOf("الكل") + servers.map(Server::sourceLabel).distinct()
            sources.forEach { source ->
                FilterChip(selected = sourceFilter == source, onClick = { sourceFilter = source }, label = { Text(source) })
            }
        }
        LazyColumn(
            modifier = Modifier.weight(1f).padding(top = 8.dp).pointerInput(onRefresh) {
                var pullDistance = 0f
                detectVerticalDragGestures(
                    onVerticalDrag = { _, dragAmount -> pullDistance += dragAmount },
                    onDragEnd = {
                        if (pullDistance > 100f) onRefresh()
                        pullDistance = 0f
                    },
                    onDragCancel = { pullDistance = 0f }
                )
            },
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (best != null) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { onSelect(best) },
                        colors = CardDefaults.cardColors(containerColor = OrvoColors.Modal),
                        border = BorderStroke(1.dp, OrvoColors.Glow),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("✦", color = OrvoColors.Glow, fontSize = 20.sp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text("الأفضل تلقائياً", fontWeight = FontWeight.Bold)
                                Text("${countryNameArabic(best.countryCode, best.country)} · ${best.host}", color = OrvoColors.SecondaryText, fontSize = 12.sp)
                            }
                            Text("${best.speedMbps.toInt()} Mbps · ${best.pingMs} ms".asEnglishDigits(), color = OrvoColors.Glow, fontSize = 11.sp)
                        }
                    }
                }
            }
            if (statuses.isNotEmpty()) {
                item {
                    Text(statuses.joinToString("   ") { source ->
                        if (source.error == null) "${source.label}: ${source.count}" else "${source.label}: غير متاح"
                    }.asEnglishDigits(), color = OrvoColors.SecondaryText, fontSize = 11.sp, modifier = Modifier.padding(vertical = 2.dp))
                }
            }
            groups.forEach { (countryKey, countryServers) ->
                val name = countryNameArabic(countryServers.first().countryCode, countryServers.first().country)
                item(key = "country-$countryKey") {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = OrvoColors.Surface),
                        border = BorderStroke(1.dp, OrvoColors.Border),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Column {
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    expanded = if (countryKey in expanded) expanded - countryKey else expanded + countryKey
                                }.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(flagFor(countryServers.first().countryCode), fontSize = 22.sp)
                                Spacer(Modifier.width(10.dp))
                                Text(name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                                Text("${countryServers.size}".asEnglishDigits(), color = OrvoColors.SecondaryText)
                                Icon(Icons.Default.ExpandMore, null, tint = OrvoColors.SecondaryText)
                            }
                            if (countryKey in expanded) {
                                countryServers.forEachIndexed { index, item ->
                                    HorizontalDivider(color = OrvoColors.Border)
                                    ServerRow(item, selected?.id == item.id) { onSelect(item) }
                                }
                            }
                        }
                    }
                }
            }
            if (filtered.isEmpty()) item { Text("لا توجد سيرفرات مطابقة", color = OrvoColors.SecondaryText, modifier = Modifier.padding(20.dp)) }
        }
    }
}

@Composable
private fun ServerRow(server: Server, active: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(server.host, color = OrvoColors.Text, fontSize = 13.sp)
            Text("${server.sourceLabel} · ${server.protocol} · ${server.sessions} جلسات".asEnglishDigits(),
                color = OrvoColors.SecondaryText, fontSize = 10.sp)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text("${server.speedMbps.toInt()} Mbps", color = OrvoColors.Glow, fontSize = 11.sp)
            Text("${server.pingMs} ms · ${(server.uptimeHours / 24).toInt()} يوم", color = OrvoColors.SecondaryText, fontSize = 10.sp)
        }
        if (active) Icon(Icons.Default.Check, null, tint = OrvoColors.Connected, modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun SettingsScreen(
    settings: AppSettings,
    store: AppStore,
    repository: ServerRepository,
    onImport: () -> Unit,
    onError: (String) -> Unit,
    onRefresh: () -> Unit,
    onClearCache: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mirrorsText by remember(settings.mirrorUrls) { mutableStateOf(settings.mirrorUrls.joinToString("\n")) }
    var feedUrl by remember(settings.remoteFeedUrl) { mutableStateOf(settings.remoteFeedUrl) }
    var username by remember(settings.defaultUsername) { mutableStateOf(settings.defaultUsername) }
    var password by remember(settings.defaultPassword) { mutableStateOf(settings.defaultPassword) }
    var resultMessage by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var clearConfirm by remember { mutableStateOf(false) }

    fun save(next: AppSettings) { scope.launch { store.saveSettings(next) } }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Text("الإعدادات", fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
        }
        item {
            SettingsCard("مصادر السيرفرات") {
                SettingSwitch("VPN Gate", settings.useVpnGate) { save(settings.copy(useVpnGate = it)) }
                SettingSwitch("خلاصة JSON عن بُعد", settings.useRemoteFeed) { save(settings.copy(useRemoteFeed = it)) }
            }
        }
        item {
            SettingsCard("روابط VPN Gate الاحتياطية") {
                OutlinedTextField(
                    mirrorsText,
                    { mirrorsText = it; save(settings.copy(mirrorUrls = it.lines().map(String::trim).filter(String::isNotBlank))) },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    label = { Text("رابط واحد في كل سطر") }
                )
                TextButton(onClick = { mirrorsText = ""; save(settings.copy(mirrorUrls = emptyList())) }) { Text("إعادة الضبط") }
            }
        }
        item {
            SettingsCard("خلاصة JSON") {
                OutlinedTextField(
                    feedUrl,
                    { feedUrl = it; save(settings.copy(remoteFeedUrl = it)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("رابط الخلاصة") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = {
                            testing = true
                            scope.launch {
                                resultMessage = runCatching { "تم العثور على ${repository.testRemote(feedUrl)} سيرفر" }
                                    .getOrElse { "فشل الاختبار: ${it.message}" }
                                testing = false
                            }
                        },
                        enabled = feedUrl.isNotBlank() && !testing
                    ) { Text(if (testing) "جارٍ الاختبار..." else "اختبار الرابط") }
                    resultMessage?.let { Text(it, Modifier.padding(start = 8.dp), color = OrvoColors.SecondaryText, fontSize = 11.sp) }
                }
                Text("المخطط: [{ id, name, country, countryCode, protocol, host, port, sourceLabel, tier, enabled, username, password, ovpnBase64 أو ovpnUrl }]",
                    color = OrvoColors.SecondaryText, fontSize = 11.sp)
            }
        }
        item {
            SettingsCard("بيانات دخول مخصصة") {
                OutlinedTextField(username, { username = it; save(settings.copy(defaultUsername = it)) },
                    modifier = Modifier.fillMaxWidth(), label = { Text("اسم المستخدم") }, singleLine = true)
                OutlinedTextField(password, { password = it; save(settings.copy(defaultPassword = it)) },
                    modifier = Modifier.fillMaxWidth(), label = { Text("كلمة المرور") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation())
            }
        }
        item {
            SettingsCard("الاستيراد اليدوي") {
                Button(onClick = onImport) { Text("استيراد ملف .ovpn") }
                settings.localImports.forEach { item ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                item.name,
                                { name -> save(settings.copy(localImports = settings.localImports.map { if (it.id == item.id) it.copy(name = name) else it })) },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                label = { Text("اسم السيرفر") }
                            )
                            TextButton(onClick = { save(settings.copy(localImports = settings.localImports.filterNot { it.id == item.id })) }) {
                                Text("حذف", color = OrvoColors.Error)
                            }
                        }
                        OutlinedTextField(
                            item.username,
                            { value -> save(settings.copy(localImports = settings.localImports.map { if (it.id == item.id) it.copy(username = value) else it })) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("اسم المستخدم (اختياري)") }
                        )
                        OutlinedTextField(
                            item.password,
                            { value -> save(settings.copy(localImports = settings.localImports.map { if (it.id == item.id) it.copy(password = value) else it })) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("كلمة المرور (اختيارية)") },
                            visualTransformation = PasswordVisualTransformation()
                        )
                    }
                }
            }
        }
        item {
            SettingsCard("الاتصال") {
                SettingSwitch("الأفضل تلقائياً", settings.autoBest) { save(settings.copy(autoBest = it)) }
                Text("البروتوكول المفضل", color = OrvoColors.SecondaryText, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(PreferredProtocol.AUTO, PreferredProtocol.UDP, PreferredProtocol.TCP).forEach { protocol ->
                        val label = when (protocol) {
                            PreferredProtocol.AUTO -> "تلقائي"
                            PreferredProtocol.UDP -> "UDP"
                            PreferredProtocol.TCP -> "TCP"
                        }
                        FilterChip(
                            selected = settings.preferredProtocol == protocol,
                            onClick = { save(settings.copy(preferredProtocol = protocol)) },
                            label = { Text(label) }
                        )
                    }
                }
                Text("استثناء التطبيقات غير متاح في محرك OpenVPN المرفق حالياً.", color = OrvoColors.SecondaryText, fontSize = 11.sp)
                OutlinedButton(onClick = {
                    val intent = android.content.Intent(android.provider.Settings.ACTION_VPN_SETTINGS)
                    runCatching { context.startActivity(intent) }.onFailure { onError("تعذر فتح إعدادات VPN") }
                }) { Text("إعدادات VPN في Android") }
            }
        }
        item {
            SettingsCard("التخزين") {
                Button(onClick = onRefresh) { Text("تحديث الآن") }
                OutlinedButton(onClick = { clearConfirm = true }) { Text("مسح ذاكرة التخزين المؤقت") }
            }
        }
        item {
            SettingsCard("حول أوريفو VPN") {
                Text("أوريفو VPN · 1.0".asEnglishDigits(), color = OrvoColors.Text)
                Text("تُدار مرحّلات VPN Gate العامة من متطوعين مستقلين من أطراف ثالثة. لا يجمع التطبيق أي بيانات مستخدم.",
                    color = OrvoColors.SecondaryText, fontSize = 12.sp)
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
    if (clearConfirm) {
        AlertDialog(
            onDismissRequest = { clearConfirm = false },
            title = { Text("مسح التخزين المؤقت؟") },
            text = { Text("سيتم حذف قائمة السيرفرات المحفوظة محلياً.") },
            confirmButton = {
                TextButton(onClick = { onClearCache(); clearConfirm = false }) { Text("مسح") }
            },
            dismissButton = { TextButton(onClick = { clearConfirm = false }) { Text("إلغاء") } }
        )
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = OrvoColors.Surface),
        border = BorderStroke(1.dp, OrvoColors.Border),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, color = OrvoColors.Text)
            content()
        }
    }
}

@Composable
private fun SettingSwitch(title: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), color = OrvoColors.Text)
        Switch(checked, onCheckedChange = onChecked)
    }
}

private fun statusLabel(state: ConnectionState): String = when (state) {
    ConnectionState.CONNECTED -> "متصل"
    ConnectionState.CONNECTING -> "جاري الاتصال..."
    ConnectionState.DISCONNECTED, ConnectionState.IDLE, ConnectionState.READYFORCONNECT -> "غير متصل"
    ConnectionState.DISCONNECTING -> "جارٍ قطع الاتصال..."
    ConnectionState.PERMISSION_NOT_GRANTED -> "يلزم السماح باتصال VPN"
}

private fun statusColor(state: ConnectionState): Color = when (state) {
    ConnectionState.CONNECTED -> OrvoColors.Connected
    ConnectionState.CONNECTING -> OrvoColors.Connecting
    ConnectionState.DISCONNECTED, ConnectionState.IDLE, ConnectionState.READYFORCONNECT -> OrvoColors.Disconnected
    ConnectionState.DISCONNECTING -> OrvoColors.Connecting
    ConnectionState.PERMISSION_NOT_GRANTED -> OrvoColors.Error
}

private fun formatDuration(seconds: Long): String =
    String.format(Locale.US, "%02d:%02d:%02d", seconds / 3600, (seconds / 60) % 60, seconds % 60)

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> String.format(Locale.US, "%.2f GB", bytes / 1_000_000_000.0)
    bytes >= 1_000_000 -> String.format(Locale.US, "%.2f MB", bytes / 1_000_000.0)
    bytes >= 1_000 -> String.format(Locale.US, "%.1f KB", bytes / 1_000.0)
    else -> "$bytes B"
}

private fun formatRate(bytesPerSecond: Long): String = String.format(Locale.US, "%.2f Mbps", bytesPerSecond * 8 / 1_000_000.0)

private fun flagFor(code: String): String {
    if (code.length != 2 || code.any { it !in 'A'..'Z' && it !in 'a'..'z' }) return "🌐"
    return code.uppercase().map { char ->
        String(Character.toChars(0x1F1E6 + char.code - 'A'.code))
    }.joinToString("")
}

private fun queryDisplayName(context: android.content.Context, uri: Uri): String {
    val cursor = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
    return cursor?.use {
        if (it.moveToFirst()) it.getString(0) else "سيرفر محلي"
    } ?: "سيرفر محلي"
}
