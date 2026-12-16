package com.goutoujunshi.android.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.goutoujunshi.android.data.AppSettings
import com.goutoujunshi.android.model.ChatSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Accessibility service that detects active mainstream chat apps,
 * caches the latest valid chat window snapshot with throttling,
 * reads the current chat window on demand, and fills selected replies
 * into the active chat input box without ever auto-sending.
 */
class ChatAccessibilityService : AccessibilityService() {

    private lateinit var settings: AppSettings
    private var lastPassiveScanElapsedMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        runCatching {
            settings = AppSettings(this)
            instance = this
            _isConnected.value = true
            _lastDiagnostic.value = "无障碍服务已连接，等待进入微信/QQ聊天窗口"
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        runCatching {
            val pkg = event?.packageName?.toString() ?: return
            if (pkg == applicationContext.packageName || pkg == "com.android.systemui") return

            val isSupported = settings.isPackageEnabled(pkg)
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                _activePackageName.value = pkg
                _isInSupportedChatApp.value = isSupported
            }

            // Passively cache the latest valid chat snapshot (throttled to 450ms)
            // so tapping the floating ball always has fresh messages even if window focus shifts.
            if (isSupported) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastPassiveScanElapsedMs >= 450L) {
                    lastPassiveScanElapsedMs = now
                    val output = scanBestChatWindow(preferredPackage = pkg)
                    if (output != null && output.snapshot.messages.isNotEmpty()) {
                        _lastSnapshot.value = output.snapshot
                    }
                }
            }
        }
    }

    override fun onInterrupt() {
        // Keep service alive gracefully
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) {
            instance = null
        }
        _isConnected.value = false
        _isInSupportedChatApp.value = false
    }

    /**
     * Capture the current chat window snapshot on demand.
     * Falls back to the latest cached snapshot (within 45 seconds) if the live window momentarily loses focus.
     */
    fun captureCurrentChat(): ChatSnapshot? {
        return runCatching {
            val live = scanBestChatWindow(preferredPackage = _activePackageName.value)
            if (live != null && live.snapshot.messages.isNotEmpty()) {
                _lastSnapshot.value = live.snapshot
                return@runCatching live.snapshot
            }

            val cached = _lastSnapshot.value
            val isFreshCache = cached != null &&
                cached.messages.isNotEmpty() &&
                (System.currentTimeMillis() - cached.capturedAtMillis) <= 45_000L &&
                (_activePackageName.value.isBlank() || cached.packageName == _activePackageName.value)

            if (isFreshCache) {
                return@runCatching cached
            }
            live?.snapshot ?: cached
        }.getOrNull()
    }

    /**
     * Fill text into the active chat input box. Never clicks Send automatically.
     * Falls back to copying into clipboard if the target app blocks ACTION_SET_TEXT.
     */
    fun fillReplyIntoChatInput(text: String): FillResult {
        val filled = runCatching {
            val roots = collectCandidateRoots()
            for (root in roots) {
                val editNode = findBottomEditText(root) ?: continue
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                }
                if (editNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                    return@runCatching true
                }
            }
            false
        }.getOrDefault(false)

        if (filled) return FillResult.FILLED_DIRECTLY
        copyToClipboard(this, text)
        return FillResult.COPIED_TO_CLIPBOARD
    }

    private fun scanBestChatWindow(preferredPackage: String): ChatScreenParser.ParseOutput? {
        val dm = resources.displayMetrics
        val roots = collectCandidateRoots()
        if (roots.isEmpty()) {
            _lastDiagnostic.value = "未获取到应用窗口根节点（可能系统限制了窗口读取或无障碍未完全就绪）"
            return null
        }

        var best: ChatScreenParser.ParseOutput? = null
        val diagParts = ArrayList<String>()

        for (root in roots) {
            val pkg = runCatching { root.packageName?.toString().orEmpty() }.getOrDefault("")
            if (pkg.isEmpty() || pkg == applicationContext.packageName || pkg == "com.android.systemui") {
                continue
            }
            val parsed = ChatScreenParser.parseWithDebug(
                root = root,
                packageName = pkg,
                screenWidth = dm.widthPixels,
                screenHeight = dm.heightPixels
            )
            val listTag = if (parsed.debug.usedListContainer) "列表" else "全屏"
            diagParts.add("$pkg($listTag,节点=${parsed.debug.totalNodesVisited},文本=${parsed.debug.textNodesFound},气泡=${parsed.debug.messageCount})")

            val isBetter = when {
                best == null -> true
                parsed.snapshot.messages.size > best.snapshot.messages.size -> true
                parsed.snapshot.messages.size == best.snapshot.messages.size &&
                    pkg == preferredPackage &&
                    best.snapshot.packageName != preferredPackage -> true
                else -> false
            }
            if (isBetter) {
                best = parsed
            }
        }

        _lastDiagnostic.value = if (diagParts.isEmpty()) {
            "未检测到非系统应用窗口"
        } else {
            diagParts.joinToString(" | ")
        }
        return best
    }

    private fun collectCandidateRoots(): List<AccessibilityNodeInfo> {
        val ownPkg = applicationContext.packageName
        val roots = ArrayList<AccessibilityNodeInfo>()

        val windowList = runCatching { windows }.getOrNull().orEmpty()
        // Prioritize TYPE_APPLICATION windows belonging to enabled chat apps
        val appWindows = windowList
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { win ->
                val pkg = runCatching { win.root?.packageName?.toString().orEmpty() }.getOrDefault("")
                if (settings.isPackageEnabled(pkg)) 1 else 0
            }

        for (win in appWindows) {
            val r = runCatching { win.root }.getOrNull() ?: continue
            val pkg = runCatching { r.packageName?.toString().orEmpty() }.getOrDefault("")
            if (pkg.isNotEmpty() && pkg != ownPkg && pkg != "com.android.systemui") {
                roots.add(r)
            }
        }

        val active = runCatching { rootInActiveWindow }.getOrNull()
        if (active != null) {
            val pkg = runCatching { active.packageName?.toString().orEmpty() }.getOrDefault("")
            if (pkg.isNotEmpty() && pkg != ownPkg && pkg != "com.android.systemui") {
                roots.add(active)
            }
        }
        return roots
    }

    private fun findBottomEditText(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val candidates = ArrayList<AccessibilityNodeInfo>()
        collectEditTexts(root, candidates, 0)
        if (candidates.isEmpty()) return null
        return candidates.maxByOrNull { node ->
            val rect = android.graphics.Rect()
            runCatching { node.getBoundsInScreen(rect) }
            rect.bottom
        }
    }

    private fun collectEditTexts(
        node: AccessibilityNodeInfo,
        out: MutableList<AccessibilityNodeInfo>,
        depth: Int
    ) {
        if (depth > 50 || out.size > 20) return
        val cls = runCatching { node.className?.toString().orEmpty() }.getOrDefault("")
        val editable = runCatching {
            node.isEditable || cls.contains("EditText", ignoreCase = true)
        }.getOrDefault(false)
        if (editable) {
            out.add(node)
        }
        val count = runCatching { node.childCount }.getOrDefault(0)
        for (i in 0 until count) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            collectEditTexts(child, out, depth + 1)
        }
    }

    enum class FillResult {
        FILLED_DIRECTLY,
        COPIED_TO_CLIPBOARD
    }

    companion object {
        @Volatile
        var instance: ChatAccessibilityService? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _activePackageName = MutableStateFlow("")
        val activePackageName: StateFlow<String> = _activePackageName.asStateFlow()

        private val _isInSupportedChatApp = MutableStateFlow(false)
        val isInSupportedChatApp: StateFlow<Boolean> = _isInSupportedChatApp.asStateFlow()

        private val _lastSnapshot = MutableStateFlow<ChatSnapshot?>(null)
        val lastSnapshot: StateFlow<ChatSnapshot?> = _lastSnapshot.asStateFlow()

        private val _lastDiagnostic = MutableStateFlow("")
        val lastDiagnostic: StateFlow<String> = _lastDiagnostic.asStateFlow()

        fun copyToClipboard(context: Context, text: String) {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("狗头军师回复", text))
        }
    }
}
