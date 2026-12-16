package com.goutoujunshi.android.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.goutoujunshi.android.GoutouApplication
import com.goutoujunshi.android.MainActivity
import com.goutoujunshi.android.R
import com.goutoujunshi.android.accessibility.ChatAccessibilityService
import com.goutoujunshi.android.ai.KnowledgePackLoader
import com.goutoujunshi.android.model.AdvisorResult
import com.goutoujunshi.android.model.ChatMessage
import com.goutoujunshi.android.model.ChatSnapshot
import com.goutoujunshi.android.model.ScenarioMeta
import com.goutoujunshi.android.model.Speaker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Foreground overlay service providing a draggable floating advisor bubble
 * and a half-screen reply panel over WeChat, QQ, and other mainstream chat apps.
 */
class FloatingAdvisorService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var app: GoutouApplication
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var bubbleView: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null

    private var panelView: View? = null
    private var panelParams: WindowManager.LayoutParams? = null

    private var scenarios: List<ScenarioMeta> = emptyList()
    private var selectedScenarioId: String = "reply"
    private var currentSnapshot: ChatSnapshot? = null
    private var analyzeJob: Job? = null

    // Panel dynamic views
    private var headerTitleView: TextView? = null
    private var headerSubtitleView: TextView? = null
    private var scenarioRowView: LinearLayout? = null
    private var resultContainerView: LinearLayout? = null
    private var transcriptPreviewView: TextView? = null

    override fun onCreate() {
        super.onCreate()
        app = application as GoutouApplication
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        scenarios = KnowledgePackLoader.load(this).scenarios
        selectedScenarioId = scenarios.firstOrNull()?.id ?: "reply"

        startForegroundWithNotification()
        _isRunning.value = true

        if (Settings.canDrawOverlays(this)) {
            createBubbleView()
            observeChatAppVisibility()
        } else {
            Toast.makeText(this, "请先授予「显示在其他应用上层」权限", Toast.LENGTH_SHORT).show()
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_REFRESH_VISIBILITY -> updateBubbleVisibility()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        analyzeJob?.cancel()
        removePanel()
        removeBubble()
        serviceScope.cancel()
        _isRunning.value = false
    }

    private fun startForegroundWithNotification() {
        val channelId = "goutoujunshi_overlay_channel"
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "狗头军师悬浮球",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "用于在微信、QQ等聊天窗口上方显示狗头军师悬浮球"
            }
            manager.createNotificationChannel(channel)
        }

        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, FloatingAdvisorService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_launcher_dog)
            .setContentTitle("狗头军师已就绪")
            .setContentText("切到微信、QQ等聊天窗口时自动显示悬浮球")
            .setContentIntent(openIntent)
            .addAction(0, "关闭悬浮球", stopIntent)
            .setOngoing(true)
            .build()

        startForeground(NOTIFICATION_ID, notification)
    }

    private fun observeChatAppVisibility() {
        serviceScope.launch {
            ChatAccessibilityService.isInSupportedChatApp.collectLatest {
                updateBubbleVisibility()
            }
        }
    }

    private fun updateBubbleVisibility() {
        val bubble = bubbleView ?: return
        val shouldShow = app.settings.overlayAlwaysVisible ||
            ChatAccessibilityService.isInSupportedChatApp.value ||
            !ChatAccessibilityService.isConnected.value
        bubble.visibility = if (shouldShow && panelView == null) View.VISIBLE else View.GONE
    }

    private fun createBubbleView() {
        val sizePx = dp(54)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#D96B27"))
                setStroke(dp(2), Color.parseColor("#FFF5E6"))
            }
            elevation = dp(6).toFloat()
        }

        val label = TextView(this).apply {
            text = "军师"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        container.addView(label)

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = resources.displayMetrics.widthPixels - sizePx - dp(12)
            y = (resources.displayMetrics.heightPixels * 0.42f).toInt()
        }

        var initialX = 0
        var initialY = 0
        var touchStartX = 0f
        var touchStartY = 0f
        var moved = false

        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchStartX).toInt()
                    val dy = (event.rawY - touchStartY).toInt()
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) {
                        moved = true
                    }
                    params.x = (initialX + dx).coerceIn(0, resources.displayMetrics.widthPixels - sizePx)
                    params.y = (initialY + dy).coerceIn(dp(40), resources.displayMetrics.heightPixels - sizePx - dp(40))
                    windowManager.updateViewLayout(container, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        openAdvisorPanel()
                    } else {
                        // Snap to nearest horizontal edge
                        val screenW = resources.displayMetrics.widthPixels
                        params.x = if (params.x + sizePx / 2 < screenW / 2) {
                            dp(8)
                        } else {
                            screenW - sizePx - dp(8)
                        }
                        windowManager.updateViewLayout(container, params)
                    }
                    true
                }
                else -> false
            }
        }

        bubbleView = container
        bubbleParams = params
        windowManager.addView(container, params)
        updateBubbleVisibility()
    }

    private fun openAdvisorPanel() {
        if (panelView != null) return
        bubbleView?.visibility = View.GONE

        // Capture current chat window BEFORE showing the panel so the chat window is topmost
        val captured = ChatAccessibilityService.instance?.captureCurrentChat()
        currentSnapshot = captured

        val dm = resources.displayMetrics
        val panelHeight = (dm.heightPixels * 0.48f).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedRect(Color.parseColor("#FFFBF8F3"), dp(20), Color.parseColor("#E6D5C3"), dp(1))
            setPadding(dp(14), dp(12), dp(14), dp(12))
            elevation = dp(12).toFloat()
        }

        // Top Header
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val titleText = TextView(this).apply {
            text = "狗头军师"
            setTextColor(Color.parseColor("#2D241E"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(null, Typeface.BOLD)
        }
        val subtitleText = TextView(this).apply {
            text = "正在读取当前聊天窗口..."
            setTextColor(Color.parseColor("#7A6855"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        headerTitleView = titleText
        headerSubtitleView = subtitleText
        titleCol.addView(titleText)
        titleCol.addView(subtitleText)

        val clipboardBtn = smallActionChip("读剪贴板", Color.parseColor("#EFE5D8"), Color.parseColor("#5C4433")) {
            analyzeFromClipboard()
        }
        val refreshBtn = smallActionChip("重读", Color.parseColor("#EFE5D8"), Color.parseColor("#5C4433")) {
            refreshCaptureAndAnalyze()
        }
        val closeBtn = smallActionChip("收起", Color.parseColor("#E8DDD0"), Color.parseColor("#2D241E")) {
            removePanel()
            updateBubbleVisibility()
        }

        headerRow.addView(titleCol)
        headerRow.addView(clipboardBtn)
        headerRow.addView(spaceView(dp(5), 1))
        headerRow.addView(refreshBtn)
        headerRow.addView(spaceView(dp(5), 1))
        headerRow.addView(closeBtn)
        root.addView(headerRow)

        // Scenario chips bar
        val scenarioScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(8), 0, dp(6))
        }
        val scenarioRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        scenarioRowView = scenarioRow
        scenarioScroll.addView(scenarioRow)
        root.addView(scenarioScroll)
        rebuildScenarioChips()

        // Collapsible captured transcript preview
        val previewToggle = TextView(this).apply {
            text = "查看已识别的聊天上下文 ▾"
            setTextColor(Color.parseColor("#B85216"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2), 0, dp(4))
        }
        val previewBox = TextView(this).apply {
            visibility = View.GONE
            background = roundedRect(Color.parseColor("#F4ECE1"), dp(10))
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setTextColor(Color.parseColor("#4A3B2F"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            maxLines = 8
        }
        transcriptPreviewView = previewBox
        previewToggle.setOnClickListener {
            val showing = previewBox.visibility == View.VISIBLE
            previewBox.visibility = if (showing) View.GONE else View.VISIBLE
            previewToggle.text = if (showing) "查看已识别的聊天上下文 ▾" else "收起已识别的聊天上下文 ▴"
        }
        root.addView(previewToggle)
        root.addView(previewBox)

        // Scrollable results area
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            setPadding(0, dp(6), 0, 0)
        }
        val resultsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        resultContainerView = resultsContainer
        scroll.addView(resultsContainer)
        root.addView(scroll)

        val params = WindowManager.LayoutParams(
            dm.widthPixels - dp(20),
            panelHeight,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(12)
        }

        panelView = root
        panelParams = params
        windowManager.addView(root, params)

        updateHeaderFromSnapshot(captured)
        if (captured == null) {
            renderEmptyOrError("无障碍服务未连接，请先在狗头军师 App 首页开启「无障碍权限」和「电池白名单」。")
        } else if (captured.messages.isEmpty()) {
            val diag = ChatAccessibilityService.lastDiagnostic.value
            renderEmptyOrError(
                "当前页面未识别到聊天气泡。请确认已在微信/QQ 具体好友聊天页内，然后点右上角「重读屏幕」。\n\n读屏诊断：$diag"
            )
        } else if (app.settings.autoAnalyzeOnOpen) {
            triggerAnalysis()
        } else {
            renderReadyToAnalyzeButton()
        }
    }

    private fun refreshCaptureAndAnalyze() {
        // Temporarily hide panel for 220ms so accessibility reads the underlying chat window cleanly
        panelView?.visibility = View.GONE
        panelView?.postDelayed({
            val captured = ChatAccessibilityService.instance?.captureCurrentChat()
            currentSnapshot = captured
            panelView?.visibility = View.VISIBLE
            updateHeaderFromSnapshot(captured)
            if (captured == null || captured.messages.isEmpty()) {
                val diag = ChatAccessibilityService.lastDiagnostic.value
                renderEmptyOrError("仍未识别到聊天气泡。\n读屏诊断：$diag")
            } else {
                triggerAnalysis()
            }
        }, 220)
    }

    private fun analyzeFromClipboard() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            Toast.makeText(this, "剪贴板为空，请先复制对方的消息", Toast.LENGTH_SHORT).show()
            return
        }
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { line ->
            when {
                line.startsWith("我：") || line.startsWith("我:") -> ChatMessage(Speaker.ME, line.drop(2).trim())
                line.startsWith("对方：") || line.startsWith("对方:") -> ChatMessage(Speaker.OTHER, line.drop(3).trim())
                else -> ChatMessage(Speaker.OTHER, line)
            }
        }
        val snapshot = ChatSnapshot(
            packageName = currentSnapshot?.packageName ?: "clipboard",
            appName = currentSnapshot?.appName ?: "剪贴板",
            partnerName = currentSnapshot?.partnerName ?: "",
            messages = lines
        )
        currentSnapshot = snapshot
        updateHeaderFromSnapshot(snapshot)
        triggerAnalysis()
    }

    private fun updateHeaderFromSnapshot(snapshot: ChatSnapshot?) {
        if (snapshot == null) {
            headerTitleView?.text = "狗头军师"
            headerSubtitleView?.text = "未连接无障碍服务"
            transcriptPreviewView?.text = "暂无抓取内容"
            return
        }
        val partner = snapshot.partnerName.ifBlank { "当前对象" }
        val matched = app.memoryStore.findContactByPartnerName(partner)
        val profileTag = if (matched != null) " · 已匹配档案" else ""
        headerTitleView?.text = "${snapshot.appName} · $partner"
        headerSubtitleView?.text = "已识别 ${snapshot.messages.size} 条消息$profileTag"
        transcriptPreviewView?.text = snapshot.toFormattedTranscript().ifBlank { "未识别到文本气泡" }
    }

    private fun rebuildScenarioChips() {
        val row = scenarioRowView ?: return
        row.removeAllViews()
        for (scenario in scenarios) {
            val selected = scenario.id == selectedScenarioId
            val chip = TextView(this).apply {
                text = scenario.label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(if (selected) Color.WHITE else Color.parseColor("#5C4433"))
                setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                background = roundedRect(
                    if (selected) Color.parseColor("#D96B27") else Color.parseColor("#EFE5D8"),
                    dp(16)
                )
                setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener {
                    selectedScenarioId = scenario.id
                    rebuildScenarioChips()
                    if (currentSnapshot != null && currentSnapshot!!.messages.isNotEmpty()) {
                        triggerAnalysis()
                    }
                }
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(6)
            }
            row.addView(chip, lp)
        }
    }

    private fun renderReadyToAnalyzeButton() {
        val container = resultContainerView ?: return
        container.removeAllViews()
        val btn = TextView(this).apply {
            text = "军师出招（生成 3 条回复）"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(null, Typeface.BOLD)
            background = roundedRect(Color.parseColor("#D96B27"), dp(12))
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setOnClickListener { triggerAnalysis() }
        }
        container.addView(btn)
    }

    private fun triggerAnalysis() {
        val snapshot = currentSnapshot
        if (snapshot == null || snapshot.messages.isEmpty()) {
            renderEmptyOrError("没有可分析的聊天记录，请先进入具体聊天窗口再点「重读屏幕」。")
            return
        }

        analyzeJob?.cancel()
        renderLoading()

        analyzeJob = serviceScope.launch {
            try {
                val result = app.advisorEngine.analyze(
                    snapshot = snapshot,
                    scenarioId = selectedScenarioId
                )
                result.fold(
                    onSuccess = { renderAdvisorResult(it, snapshot) },
                    onFailure = { err ->
                        renderEmptyOrError(err.message ?: "请求失败，请检查网络和模型配置")
                    }
                )
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                renderEmptyOrError("分析异常：${t.message ?: t.javaClass.simpleName}")
            }
        }
    }

    private fun renderLoading() {
        val container = resultContainerView ?: return
        container.removeAllViews()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(28), 0, dp(28))
        }
        val spinner = ProgressBar(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
        }
        val text = TextView(this).apply {
            text = "  军师正在看局势、编排 3 套回复..."
            setTextColor(Color.parseColor("#7A6855"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        }
        row.addView(spinner)
        row.addView(text)
        container.addView(row)
    }

    private fun renderEmptyOrError(message: String) {
        val container = resultContainerView ?: return
        container.removeAllViews()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedRect(Color.parseColor("#FFF0E6"), dp(12))
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val tv = TextView(this).apply {
            text = message
            setTextColor(Color.parseColor("#9A3D0E"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        box.addView(tv)
        if (currentSnapshot != null && currentSnapshot!!.messages.isNotEmpty()) {
            box.addView(spaceView(1, dp(10)))
            val retryBtn = smallActionChip("立即重试", Color.parseColor("#D96B27"), Color.WHITE) {
                triggerAnalysis()
            }
            box.addView(retryBtn)
        }
        container.addView(box)
    }

    private fun renderAdvisorResult(result: AdvisorResult, snapshot: ChatSnapshot) {
        val container = resultContainerView ?: return
        container.removeAllViews()

        if (result.emotionGrounding.isNotBlank()) {
            val grounding = TextView(this).apply {
                text = result.emotionGrounding
                setTextColor(Color.parseColor("#4A3B2F"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                background = roundedRect(Color.parseColor("#F5EDE2"), dp(10))
                setPadding(dp(10), dp(8), dp(10), dp(8))
            }
            container.addView(grounding)
            container.addView(spaceView(1, dp(8)))
        }

        // 3 Reply Cards
        for (option in result.replies) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedRect(Color.WHITE, dp(12), Color.parseColor("#E6D5C3"), dp(1))
                setPadding(dp(12), dp(9), dp(12), dp(9))
                setOnClickListener { fillAndCollapse(option.text) }
            }

            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val badgeBg = when (option.style) {
                "flirt" -> Color.parseColor("#FDE8DC")
                "firm" -> Color.parseColor("#E7ECEF")
                else -> Color.parseColor("#E8F3E8")
            }
            val badgeFg = when (option.style) {
                "flirt" -> Color.parseColor("#B85216")
                "firm" -> Color.parseColor("#2F4858")
                else -> Color.parseColor("#2D6A4F")
            }
            val badge = TextView(this).apply {
                text = option.label
                setTextColor(badgeFg)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                background = roundedRect(badgeBg, dp(8))
                setPadding(dp(8), dp(3), dp(8), dp(3))
            }
            val intentTv = TextView(this).apply {
                text = if (option.intent.isNotBlank()) "  ${option.intent}" else ""
                setTextColor(Color.parseColor("#8A7765"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            topRow.addView(badge)
            topRow.addView(intentTv)
            card.addView(topRow)

            val replyBody = TextView(this).apply {
                text = option.text
                setTextColor(Color.parseColor("#1F1915"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                setPadding(0, dp(8), 0, dp(10))
            }
            card.addView(replyBody)

            val actionsRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            val copyBtn = smallActionChip("复制", Color.parseColor("#F2EAE0"), Color.parseColor("#5C4433")) {
                ChatAccessibilityService.copyToClipboard(this, option.text)
                Toast.makeText(this, "已复制到剪贴板", Toast.LENGTH_SHORT).show()
            }
            val fillBtn = smallActionChip("填入输入框", Color.parseColor("#D96B27"), Color.WHITE) {
                fillAndCollapse(option.text)
            }
            actionsRow.addView(copyBtn)
            actionsRow.addView(spaceView(dp(8), 1))
            actionsRow.addView(fillBtn)
            card.addView(actionsRow)

            container.addView(card)
            container.addView(spaceView(1, dp(8)))
        }

        // Collapsible Details (Facts + Timing + Follow-up branches)
        val detailsBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = roundedRect(Color.parseColor("#F6F0E8"), dp(10))
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val lines = buildList {
            if (result.primaryRecommendation.isNotBlank()) add("首选建议：${result.primaryRecommendation}")
            if (result.factsSummary.isNotBlank()) add("事实与边界：${result.factsSummary}")
            if (result.timing.isNotBlank()) add("发送时机：${result.timing}")
            if (result.followUpPositive.isNotBlank()) add("对方积极：${result.followUpPositive}")
            if (result.followUpAmbiguous.isNotBlank()) add("对方含糊：${result.followUpAmbiguous}")
            if (result.followUpNoReply.isNotBlank()) add("对方不回：${result.followUpNoReply}")
        }
        detailsBody.addView(
            TextView(this).apply {
                text = lines.joinToString("\n\n")
                setTextColor(Color.parseColor("#4A3B2F"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            }
        )

        if (result.suggestedMemoryNote.isNotBlank() && app.memoryStore.isMemoryWritable()) {
            val matchedContact = app.memoryStore.findContactByPartnerName(snapshot.partnerName)
            if (matchedContact != null) {
                detailsBody.addView(spaceView(1, dp(8)))
                val saveMemBtn = smallActionChip(
                    "记入「${matchedContact.name}」档案：${result.suggestedMemoryNote.take(18)}...",
                    Color.parseColor("#EFE5D8"),
                    Color.parseColor("#5C4433")
                ) {
                    val saved = app.memoryStore.addEvent(
                        subjectId = matchedContact.id,
                        content = result.suggestedMemoryNote,
                        scope = "hypothesis",
                        sourceType = "assistant_inference",
                        confidence = "medium"
                    )
                    Toast.makeText(
                        this,
                        if (saved) "已记录到「${matchedContact.name}」档案（可在App内随时撤销）" else "当前未启用记忆写入",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                detailsBody.addView(saveMemBtn)
            }
        }

        val toggleDetails = TextView(this).apply {
            text = "展开理由、发送时机与后续分支 ▾"
            setTextColor(Color.parseColor("#B85216"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(dp(2), dp(4), dp(2), dp(6))
            setOnClickListener {
                val show = detailsBody.visibility != View.VISIBLE
                detailsBody.visibility = if (show) View.VISIBLE else View.GONE
                text = if (show) "收起理由与后续分支 ▴" else "展开理由、发送时机与后续分支 ▾"
            }
        }
        container.addView(toggleDetails)
        container.addView(detailsBody)
    }

    private fun fillAndCollapse(text: String) {
        removePanel()
        updateBubbleVisibility()
        // Wait briefly for the chat app window to regain focus before filling
        bubbleView?.postDelayed({
            val svc = ChatAccessibilityService.instance
            if (svc == null) {
                ChatAccessibilityService.copyToClipboard(this, text)
                Toast.makeText(this, "已复制到剪贴板，请直接粘贴", Toast.LENGTH_SHORT).show()
                return@postDelayed
            }
            when (svc.fillReplyIntoChatInput(text)) {
                ChatAccessibilityService.FillResult.FILLED_DIRECTLY ->
                    Toast.makeText(this, "已填入输入框，请确认后发送", Toast.LENGTH_SHORT).show()
                ChatAccessibilityService.FillResult.COPIED_TO_CLIPBOARD ->
                    Toast.makeText(this, "已复制到剪贴板，请粘贴发送", Toast.LENGTH_SHORT).show()
            }
        }, 120)
    }

    private fun smallActionChip(
        text: String,
        bgColor: Int,
        textColor: Int,
        onClick: () -> Unit
    ): TextView {
        return TextView(this).apply {
            this.text = text
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(null, Typeface.BOLD)
            background = roundedRect(bgColor, dp(10))
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { onClick() }
        }
    }

    private fun roundedRect(fillColor: Int, radiusPx: Int, strokeColor: Int = 0, strokeWidth: Int = 0): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx.toFloat()
            setColor(fillColor)
            if (strokeWidth > 0) {
                setStroke(strokeWidth, strokeColor)
            }
        }
    }

    private fun spaceView(widthPx: Int, heightPx: Int): View {
        return View(this).apply {
            layoutParams = LinearLayout.LayoutParams(widthPx, heightPx)
        }
    }

    private fun removePanel() {
        panelView?.let {
            runCatching { windowManager.removeView(it) }
        }
        panelView = null
        panelParams = null
    }

    private fun removeBubble() {
        bubbleView?.let {
            runCatching { windowManager.removeView(it) }
        }
        bubbleView = null
        bubbleParams = null
    }

    private fun overlayWindowType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    companion object {
        const val ACTION_STOP = "com.goutoujunshi.android.action.STOP_OVERLAY"
        const val ACTION_REFRESH_VISIBILITY = "com.goutoujunshi.android.action.REFRESH_VISIBILITY"
        private const val NOTIFICATION_ID = 10086

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, FloatingAdvisorService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingAdvisorService::class.java))
        }
    }
}
