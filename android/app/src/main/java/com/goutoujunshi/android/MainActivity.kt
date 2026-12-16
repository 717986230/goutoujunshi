package com.goutoujunshi.android

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.goutoujunshi.android.accessibility.ChatAccessibilityService
import com.goutoujunshi.android.ai.KnowledgePackLoader
import com.goutoujunshi.android.data.ProviderPresets
import com.goutoujunshi.android.model.AdvisorResult
import com.goutoujunshi.android.model.ChatMessage
import com.goutoujunshi.android.model.ChatSnapshot
import com.goutoujunshi.android.model.ContactProfile
import com.goutoujunshi.android.model.Speaker
import com.goutoujunshi.android.model.SupportedApps
import com.goutoujunshi.android.model.UserProfile
import com.goutoujunshi.android.overlay.FloatingAdvisorService
import kotlinx.coroutines.launch

private val WarmColorScheme = lightColorScheme(
    primary = Color(0xFFD96B27),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFDE8DC),
    onPrimaryContainer = Color(0xFF5C2300),
    secondary = Color(0xFF7A6855),
    background = Color(0xFFFBF8F3),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFF3EBE0),
    onBackground = Color(0xFF2D241E),
    onSurface = Color(0xFF2D241E)
)

class MainActivity : ComponentActivity() {

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* optional on Android 13+ */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        val app = application as GoutouApplication
        setContent {
            MaterialTheme(colorScheme = WarmColorScheme) {
                GoutouMainScreen(app = app)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GoutouMainScreen(app: GoutouApplication) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val titles = listOf("狗头军师", "军师试炼", "关系档案", "模型设置")

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(titles[selectedTab], fontWeight = FontWeight.Bold, fontSize = 19.sp)
                        if (selectedTab == 0) {
                            Text(
                                "微信 / QQ 等主流聊天悬浮军师",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Home, contentDescription = "首页") },
                    label = { Text("首页") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = "试炼") },
                    label = { Text("试炼") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.People, contentDescription = "档案") },
                    label = { Text("档案") }
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = "设置") },
                    label = { Text("设置") }
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (selectedTab) {
                0 -> HomeTab(app)
                1 -> ManualAdvisorTab(app)
                2 -> ProfilesTab(app)
                3 -> SettingsTab(app)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeTab(app: GoutouApplication) {
    val context = LocalContext.current
    val accessibilityConnected by ChatAccessibilityService.isConnected.collectAsState()
    val overlayRunning by FloatingAdvisorService.isRunning.collectAsState()
    var canDrawOverlays by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    val powerManager = remember { context.getSystemService(Context.POWER_SERVICE) as PowerManager }
    var ignoringBatteryOpt by remember {
        mutableStateOf(powerManager.isIgnoringBatteryOptimizations(context.packageName))
    }
    var alwaysShowBubble by remember { mutableStateOf(app.settings.overlayAlwaysVisible) }
    var autoAnalyze by remember { mutableStateOf(app.settings.autoAnalyzeOnOpen) }
    var enabledPkgs by remember { mutableStateOf(app.settings.enabledPackages) }

    LaunchedEffect(overlayRunning, accessibilityConnected) {
        canDrawOverlays = Settings.canDrawOverlays(context)
        ignoringBatteryOpt = powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Quick Start & Permissions Card
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.White),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("1. 开启权限与防自动关闭（推荐全开）", fontWeight = FontWeight.Bold, fontSize = 15.sp)

                PermissionRow(
                    title = "无障碍服务（读取当前聊天窗口）",
                    subtitle = if (accessibilityConnected) "已开启，点击悬浮球即可识别左右气泡" else "未开启 · 仅在你点击悬浮球时读取屏幕",
                    granted = accessibilityConnected,
                    buttonLabel = if (accessibilityConnected) "已就绪" else "去开启",
                    onClick = {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }
                )

                HorizontalDivider(color = Color(0xFFF0E6DA))

                PermissionRow(
                    title = "悬浮窗权限（显示军师悬浮球）",
                    subtitle = if (canDrawOverlays) "已授权，可在聊天软件上方显示卡片" else "未授权 · 需要「显示在其他应用上层」",
                    granted = canDrawOverlays,
                    buttonLabel = if (canDrawOverlays) "已授权" else "去授权",
                    onClick = {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${context.packageName}")
                        )
                        context.startActivity(intent)
                    }
                )

                HorizontalDivider(color = Color(0xFFF0E6DA))

                PermissionRow(
                    title = "忽略电池优化（防无障碍自动关闭）",
                    subtitle = if (ignoringBatteryOpt) "已加入白名单，不易被系统杀后台" else "未开启 · 国产手机省电会杀后台导致无障碍关闭",
                    granted = ignoringBatteryOpt,
                    buttonLabel = if (ignoringBatteryOpt) "已白名单" else "一键加入",
                    onClick = {
                        runCatching {
                            val intent = Intent(
                                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:${context.packageName}")
                            )
                            context.startActivity(intent)
                        }.onFailure {
                            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                        }
                    }
                )

                HorizontalDivider(color = Color(0xFFF0E6DA))

                PermissionRow(
                    title = "允许后台自启动 / 多任务加锁",
                    subtitle = "在应用详情中打开「自启动 / 省电策略设为无限制」，并在多任务界面下拉锁定本应用",
                    granted = false,
                    buttonLabel = "应用详情",
                    onClick = {
                        val intent = Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:${context.packageName}")
                        )
                        context.startActivity(intent)
                    }
                )

                Spacer(modifier = Modifier.height(4.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            canDrawOverlays = Settings.canDrawOverlays(context)
                            ignoringBatteryOpt = powerManager.isIgnoringBatteryOptimizations(context.packageName)
                            if (!canDrawOverlays) {
                                Toast.makeText(context, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show()
                                val intent = Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                )
                                context.startActivity(intent)
                                return@Button
                            }
                            if (overlayRunning) {
                                FloatingAdvisorService.stop(context)
                            } else {
                                FloatingAdvisorService.start(context)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (overlayRunning) Color(0xFF5C4433) else MaterialTheme.colorScheme.primary
                        )
                    ) {
                        Text(if (overlayRunning) "关闭悬浮球" else "启动狗头军师悬浮球")
                    }
                }
            }
        }

        // Behavior toggles
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.White),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("2. 悬浮球体验设置", fontWeight = FontWeight.Bold, fontSize = 15.sp)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("始终显示悬浮球", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                        Text(
                            "关闭时，仅在进入下方勾选的聊天软件时自动显示",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                    Switch(
                        checked = alwaysShowBubble,
                        onCheckedChange = {
                            alwaysShowBubble = it
                            app.settings.overlayAlwaysVisible = it
                            if (overlayRunning) {
                                context.startService(
                                    Intent(context, FloatingAdvisorService::class.java)
                                        .setAction(FloatingAdvisorService.ACTION_REFRESH_VISIBILITY)
                                )
                            }
                        }
                    )
                }

                HorizontalDivider(color = Color(0xFFF0E6DA))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("点开悬浮球自动分析当前窗口", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                        Text(
                            "展开面板后立刻出 3 条回复，省去再点一次按钮",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                    Switch(
                        checked = autoAnalyze,
                        onCheckedChange = {
                            autoAnalyze = it
                            app.settings.autoAnalyzeOnOpen = it
                        }
                    )
                }
            }
        }

        // Supported mainstream chat apps
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.White),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("3. 适配的主流聊天软件", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(
                    "进入以下任意应用时自动弹出军师悬浮球，并识别当前聊天窗口内容：",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.secondary
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SupportedApps.ALL.forEach { chatApp ->
                        val checked = enabledPkgs.contains(chatApp.packageName)
                        FilterChip(
                            selected = checked,
                            onClick = {
                                app.settings.setPackageEnabled(chatApp.packageName, !checked)
                                enabledPkgs = app.settings.enabledPackages
                            },
                            label = { Text(chatApp.displayName, fontSize = 13.sp) }
                        )
                    }
                }
            }
        }

        // Usage tip
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFFF6EDE2)),
            shape = RoundedCornerShape(14.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("使用说明与隐私边界", fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                Text(
                    "• 打开微信/QQ 聊天窗口 → 点击侧边「军师」悬浮球 → 自动识别左右气泡并生成稳健/会撩/强势 3 条回复。\n" +
                        "• 点击「填入输入框」只会把文字填进输入框，绝不自动点击发送。\n" +
                        "• 聊天文本仅在你点击分析时发往你自己配置的模型 API，不经过任何第三方中转。",
                    fontSize = 12.sp,
                    color = Color(0xFF5C4433),
                    lineHeight = 18.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    buttonLabel: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium, fontSize = 14.sp)
            Text(
                subtitle,
                fontSize = 12.sp,
                color = if (granted) Color(0xFF2D6A4F) else MaterialTheme.colorScheme.secondary
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        OutlinedButton(onClick = onClick) {
            Text(buttonLabel, fontSize = 12.sp)
        }
    }
}

@Composable
private fun ManualAdvisorTab(app: GoutouApplication) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pack = remember { KnowledgePackLoader.load(context) }

    var partnerName by remember { mutableStateOf("") }
    var chatInput by remember {
        mutableStateOf("对方：今天加班好累啊，刚到家\n我：辛苦啦，吃饭了吗\n对方：还没呢，懒得动了")
    }
    var extraNote by remember { mutableStateOf("") }
    var selectedScenario by remember { mutableStateOf(pack.scenarios.firstOrNull()?.id ?: "reply") }
    var isLoading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<AdvisorResult?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "粘贴几句聊天记录，随时测试狗头军师（每行可用「对方：」「我：」开头）：",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.secondary
        )

        OutlinedTextField(
            value = partnerName,
            onValueChange = { partnerName = it },
            label = { Text("对象昵称/代号（可选，用于匹配档案）") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )

        OutlinedTextField(
            value = chatInput,
            onValueChange = { chatInput = it },
            label = { Text("聊天内容") },
            modifier = Modifier
                .fillMaxWidth()
                .height(130.dp)
        )

        OutlinedTextField(
            value = extraNote,
            onValueChange = { extraNote = it },
            label = { Text("补充想法/目标（可选，例如：想顺势约周末吃饭）") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            pack.scenarios.forEach { sc ->
                FilterChip(
                    selected = sc.id == selectedScenario,
                    onClick = { selectedScenario = sc.id },
                    label = { Text(sc.label) }
                )
            }
        }

        Button(
            modifier = Modifier.fillMaxWidth(),
            enabled = !isLoading,
            onClick = {
                isLoading = true
                errorMsg = null
                val msgs = chatInput.lines()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .map { line ->
                        when {
                            line.startsWith("我：") || line.startsWith("我:") ->
                                ChatMessage(Speaker.ME, line.drop(2).trim())
                            line.startsWith("对方：") || line.startsWith("对方:") ->
                                ChatMessage(Speaker.OTHER, line.drop(3).trim())
                            else -> ChatMessage(Speaker.OTHER, line)
                        }
                    }
                val snapshot = ChatSnapshot(
                    packageName = "manual",
                    appName = "手动输入",
                    partnerName = partnerName,
                    messages = msgs
                )
                scope.launch {
                    val res = app.advisorEngine.analyze(snapshot, selectedScenario, extraNote)
                    isLoading = false
                    res.fold(
                        onSuccess = { result = it },
                        onFailure = { errorMsg = it.message ?: "请求失败" }
                    )
                }
            }
        ) {
            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.height(18.dp).width(18.dp),
                    color = Color.White,
                    strokeWidth = 2.dp
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("军师思考中...")
            } else {
                Text("军师出招")
            }
        }

        errorMsg?.let { err ->
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFFFEFE6))) {
                Text(err, modifier = Modifier.padding(12.dp), color = Color(0xFF9A3D0E), fontSize = 13.sp)
            }
        }

        result?.let { adv ->
            if (adv.emotionGrounding.isNotBlank()) {
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFF5EDE2))) {
                    Text(adv.emotionGrounding, modifier = Modifier.padding(12.dp), fontSize = 13.sp)
                }
            }
            adv.replies.forEach { opt ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                opt.label,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 13.sp
                            )
                            if (opt.intent.isNotBlank()) {
                                Text(
                                    " · ${opt.intent}",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                        }
                        Text(opt.text, fontSize = 15.sp)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = {
                                ChatAccessibilityService.copyToClipboard(context, opt.text)
                                Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
                            }) {
                                Text("复制")
                            }
                        }
                    }
                }
            }
            Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("分析与后续分支", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    if (adv.primaryRecommendation.isNotBlank()) Text("首选建议：${adv.primaryRecommendation}", fontSize = 13.sp)
                    if (adv.factsSummary.isNotBlank()) Text("事实拆分：${adv.factsSummary}", fontSize = 13.sp)
                    if (adv.timing.isNotBlank()) Text("发送时机：${adv.timing}", fontSize = 13.sp)
                    if (adv.followUpPositive.isNotBlank()) Text("积极回应：${adv.followUpPositive}", fontSize = 13.sp)
                    if (adv.followUpAmbiguous.isNotBlank()) Text("含糊敷衍：${adv.followUpAmbiguous}", fontSize = 13.sp)
                    if (adv.followUpNoReply.isNotBlank()) Text("未回复：${adv.followUpNoReply}", fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun ProfilesTab(app: GoutouApplication) {
    val context = LocalContext.current
    var consentEnabled by remember { mutableStateOf(app.memoryStore.isConsentEnabled()) }
    var paused by remember { mutableStateOf(app.memoryStore.isPaused()) }
    var userProfile by remember { mutableStateOf(app.memoryStore.getUserProfile()) }
    var contacts by remember { mutableStateOf(app.memoryStore.listContacts()) }
    var editingContact by remember { mutableStateOf<ContactProfile?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var showWipeConfirm by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Consent Gate Card
            Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("本地长期记忆（仅存本机）", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text(
                                "开启后，悬浮球可根据聊天窗口昵称自动召回该对象档案与近期进展",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                        Switch(
                            checked = consentEnabled,
                            onCheckedChange = {
                                consentEnabled = it
                                app.memoryStore.setConsentEnabled(it)
                            }
                        )
                    }

                    if (consentEnabled) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("暂停自动写入新记录", fontSize = 13.sp)
                            Switch(
                                checked = paused,
                                onCheckedChange = {
                                    paused = it
                                    app.memoryStore.setPaused(it)
                                }
                            )
                        }
                        OutlinedButton(
                            onClick = { showWipeConfirm = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("一键清空全部本地档案与记忆", color = Color(0xFFB00020))
                        }
                    }
                }
            }

            if (consentEnabled) {
                // User Self Profile
                Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(16.dp)) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("我的档案（可选）", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = userProfile.mbti,
                                onValueChange = { userProfile = userProfile.copy(mbti = it) },
                                label = { Text("MBTI") },
                                modifier = Modifier.weight(1f),
                                singleLine = true
                            )
                            OutlinedTextField(
                                value = userProfile.score,
                                onValueChange = { userProfile = userProfile.copy(score = it) },
                                label = { Text("自评 0-100") },
                                modifier = Modifier.weight(1f),
                                singleLine = true
                            )
                        }
                        OutlinedTextField(
                            value = userProfile.strengths,
                            onValueChange = { userProfile = userProfile.copy(strengths = it) },
                            label = { Text("主要优势（如：真诚、会照顾人、风趣）") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = userProfile.weaknesses,
                            onValueChange = { userProfile = userProfile.copy(weaknesses = it) },
                            label = { Text("容易内耗的点（如：回复慢就焦虑）") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        Button(
                            onClick = {
                                app.memoryStore.saveUserProfile(userProfile)
                                Toast.makeText(context, "已保存我的档案", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Text("保存我的档案")
                        }
                    }
                }

                // Contacts list
                Text(
                    "对象档案（填微信/QQ备注名即可在聊屏时自动匹配）",
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )

                if (contacts.isEmpty()) {
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFF6EDE2))) {
                        Text(
                            "暂无对象档案，点击右下角 + 添加一个聊天对象吧。",
                            modifier = Modifier.padding(16.dp),
                            fontSize = 13.sp,
                            color = Color(0xFF5C4433)
                        )
                    }
                } else {
                    contacts.forEach { contact ->
                        val events = remember(contact.id, contacts) { app.memoryStore.listEvents(contact.id, 3) }
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { editingContact = contact }
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(contact.name, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                                    IconButton(onClick = {
                                        app.memoryStore.deleteContact(contact.id)
                                        contacts = app.memoryStore.listContacts()
                                    }) {
                                        Icon(Icons.Default.Delete, contentDescription = "删除", tint = Color(0xFF9A6B55))
                                    }
                                }
                                val meta = listOfNotNull(
                                    contact.mbti.takeIf { it.isNotBlank() }?.let { "MBTI: $it" },
                                    contact.score.takeIf { it.isNotBlank() }?.let { "评分: $it" },
                                    contact.relationshipStage.takeIf { it.isNotBlank() }?.let { "阶段: $it" },
                                    contact.goal.takeIf { it.isNotBlank() }?.let { "目标: $it" }
                                ).joinToString(" · ")
                                if (meta.isNotBlank()) {
                                    Text(meta, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.secondary)
                                }
                                if (contact.notes.isNotBlank()) {
                                    Text(contact.notes, fontSize = 12.5.sp)
                                }
                                if (events.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    events.forEach { ev ->
                                        Text("• ${ev.content}", fontSize = 11.5.sp, color = Color(0xFF6B5A4C))
                                    }
                                    TextButton(onClick = {
                                        app.memoryStore.deleteLatestEvent(contact.id)
                                        contacts = app.memoryStore.listContacts()
                                    }) {
                                        Text("撤销最新一条记录", fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(72.dp))
        }

        if (consentEnabled) {
            FloatingActionButton(
                onClick = { showAddDialog = true },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = "新增对象")
            }
        }
    }

    if (showAddDialog || editingContact != null) {
        ContactEditorDialog(
            initial = editingContact,
            onDismiss = {
                showAddDialog = false
                editingContact = null
            },
            onSave = { updated ->
                app.memoryStore.upsertContact(updated)
                contacts = app.memoryStore.listContacts()
                showAddDialog = false
                editingContact = null
            }
        )
    }

    if (showWipeConfirm) {
        AlertDialog(
            onDismissRequest = { showWipeConfirm = false },
            title = { Text("确认清空全部长期记忆？") },
            text = { Text("将永久删除本机保存的所有用户档案、对象档案与近期记录，无法恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    app.memoryStore.wipeAll()
                    consentEnabled = false
                    paused = false
                    userProfile = UserProfile()
                    contacts = emptyList()
                    showWipeConfirm = false
                    Toast.makeText(context, "已彻底清空全部本地记忆", Toast.LENGTH_SHORT).show()
                }) {
                    Text("确认清空", color = Color(0xFFB00020))
                }
            },
            dismissButton = {
                TextButton(onClick = { showWipeConfirm = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun ContactEditorDialog(
    initial: ContactProfile?,
    onDismiss: () -> Unit,
    onSave: (ContactProfile) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var mbti by remember { mutableStateOf(initial?.mbti ?: "") }
    var score by remember { mutableStateOf(initial?.score ?: "") }
    var stage by remember { mutableStateOf(initial?.relationshipStage ?: "") }
    var goal by remember { mutableStateOf(initial?.goal ?: "") }
    var notes by remember { mutableStateOf(initial?.notes ?: "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新增聊天对象档案" else "编辑对象档案") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("微信/QQ 备注或代号 *") },
                    singleLine = true
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = mbti,
                        onValueChange = { mbti = it },
                        label = { Text("MBTI") },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = score,
                        onValueChange = { score = it },
                        label = { Text("评分 0-100") },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                }
                OutlinedTextField(
                    value = stage,
                    onValueChange = { stage = it },
                    label = { Text("当前关系（如：刚认识/暧昧/异地）") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = goal,
                    onValueChange = { goal = it },
                    label = { Text("目标（如：约第一次见面/升温/降级止损）") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("关键背景备注") },
                    maxLines = 3
                )
            }
        },
        confirmButton = {
            Button(
                enabled = name.trim().isNotEmpty(),
                onClick = {
                    onSave(
                        ContactProfile(
                            id = initial?.id ?: "",
                            name = name.trim(),
                            mbti = mbti.trim(),
                            score = score.trim(),
                            relationshipStage = stage.trim(),
                            goal = goal.trim(),
                            notes = notes.trim()
                        )
                    )
                }
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsTab(app: GoutouApplication) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var baseUrl by remember { mutableStateOf(app.settings.apiBaseUrl) }
    var modelName by remember { mutableStateOf(app.settings.modelName) }
    var apiKey by remember { mutableStateOf(app.settings.apiKey) }
    var showKey by remember { mutableStateOf(false) }
    var proactivePref by remember { mutableStateOf(app.settings.proactivePreference) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(16.dp)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("快捷选择大模型服务商", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ProviderPresets.ALL.forEach { preset ->
                        FilterChip(
                            selected = preset.baseUrl.isNotEmpty() && baseUrl.startsWith(preset.baseUrl),
                            onClick = {
                                if (preset.baseUrl.isNotEmpty()) baseUrl = preset.baseUrl
                                if (preset.defaultModel.isNotEmpty()) modelName = preset.defaultModel
                            },
                            label = { Text(preset.name, fontSize = 12.5.sp) }
                        )
                    }
                }

                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("API Base URL (OpenAI 兼容)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                OutlinedTextField(
                    value = modelName,
                    onValueChange = { modelName = it },
                    label = { Text("模型名称 (如 deepseek-chat / gpt-4o-mini)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API Key（仅保存在本机）") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        TextButton(onClick = { showKey = !showKey }) {
                            Text(if (showKey) "隐藏" else "显示", fontSize = 12.sp)
                        }
                    }
                )

                Text("回复主动度偏好", fontWeight = FontWeight.Medium, fontSize = 13.5.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("偏稳健克制", "均衡自然", "偏主动推进").forEach { pref ->
                        FilterChip(
                            selected = proactivePref == pref,
                            onClick = { proactivePref = pref },
                            label = { Text(pref, fontSize = 12.5.sp) }
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            app.settings.apiBaseUrl = baseUrl
                            app.settings.modelName = modelName
                            app.settings.apiKey = apiKey
                            app.settings.proactivePreference = proactivePref
                            Toast.makeText(context, "设置已保存", Toast.LENGTH_SHORT).show()
                        }
                    ) {
                        Text("保存配置")
                    }

                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        enabled = !testing,
                        onClick = {
                            app.settings.apiBaseUrl = baseUrl
                            app.settings.modelName = modelName
                            app.settings.apiKey = apiKey
                            app.settings.proactivePreference = proactivePref
                            testing = true
                            testResult = null
                            scope.launch {
                                val res = app.advisorEngine.testConnection()
                                testing = false
                                testResult = res.fold(
                                    onSuccess = { "连接成功：$it" },
                                    onFailure = { "连接失败：${it.message}" }
                                )
                            }
                        }
                    ) {
                        Text(if (testing) "测试中..." else "测试连接")
                    }
                }

                testResult?.let { msg ->
                    Text(
                        msg,
                        fontSize = 12.5.sp,
                        color = if (msg.startsWith("连接成功")) Color(0xFF2D6A4F) else Color(0xFFB00020)
                    )
                }
            }
        }
    }
}
