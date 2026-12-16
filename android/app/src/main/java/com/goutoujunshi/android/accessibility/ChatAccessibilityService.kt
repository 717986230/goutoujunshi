package com.goutoujunshi.android.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.goutoujunshi.android.data.AppSettings
import com.goutoujunshi.android.model.ChatSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Accessibility service that detects active mainstream chat apps,
 * reads the current chat window on demand, and fills selected replies
 * into the active chat input box without ever auto-sending.
 */
class ChatAccessibilityService : AccessibilityService() {

    private lateinit var settings: AppSettings

    override fun onServiceConnected() {
        super.onServiceConnected()
        settings = AppSettings(this)
        instance = this
        _isConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        // Ignore our own overlay / app windows so we keep the last active chat app context
        if (pkg == applicationContext.packageName || pkg == "com.android.systemui") return

        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            _activePackageName.value = pkg
            _isInSupportedChatApp.value = settings.isPackageEnabled(pkg)
        }
    }

    override fun onInterrupt() {
        // No-op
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
     * Capture the current chat window snapshot on demand (only when the user clicks the floating ball).
     */
    fun captureCurrentChat(): ChatSnapshot? {
        val root = findActiveChatRoot() ?: return null
        val pkg = root.packageName?.toString() ?: _activePackageName.value
        val dm = resources.displayMetrics
        val snapshot = ChatScreenParser.parse(
            root = root,
            packageName = pkg,
            screenWidth = dm.widthPixels,
            screenHeight = dm.heightPixels
        )
        _lastSnapshot.value = snapshot
        return snapshot
    }

    /**
     * Fill text into the active chat input box. Never clicks Send automatically.
     * Falls back to copying into clipboard if the target app blocks ACTION_SET_TEXT.
     */
    fun fillReplyIntoChatInput(text: String): FillResult {
        val root = findActiveChatRoot()
        if (root != null) {
            val editNode = findBottomEditText(root)
            if (editNode != null) {
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                }
                val ok = editNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                if (ok) {
                    return FillResult.FILLED_DIRECTLY
                }
            }
        }
        copyToClipboard(this, text)
        return FillResult.COPIED_TO_CLIPBOARD
    }

    private fun findActiveChatRoot(): AccessibilityNodeInfo? {
        val ownPkg = applicationContext.packageName
        // Prefer interactive windows belonging to a supported chat app (ignoring our overlay window)
        val appWindows = windows
            ?.mapNotNull { it.root }
            ?.filter { node ->
                val pkg = node.packageName?.toString().orEmpty()
                pkg.isNotEmpty() && pkg != ownPkg && pkg != "com.android.systemui"
            }
            .orEmpty()

        val supported = appWindows.firstOrNull { node ->
            settings.isPackageEnabled(node.packageName?.toString().orEmpty())
        }
        if (supported != null) return supported

        val active = rootInActiveWindow
        if (active != null && active.packageName?.toString() != ownPkg) {
            return active
        }
        return appWindows.firstOrNull()
    }

    private fun findBottomEditText(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val candidates = ArrayList<AccessibilityNodeInfo>()
        collectEditTexts(root, candidates, 0)
        if (candidates.isEmpty()) return null
        return candidates.maxByOrNull { node ->
            val rect = android.graphics.Rect()
            node.getBoundsInScreen(rect)
            rect.bottom
        }
    }

    private fun collectEditTexts(
        node: AccessibilityNodeInfo,
        out: MutableList<AccessibilityNodeInfo>,
        depth: Int
    ) {
        if (depth > 28) return
        if (!node.isVisibleToUser) return
        val cls = node.className?.toString().orEmpty()
        if (node.isEditable || cls.contains("EditText", ignoreCase = true)) {
            out.add(node)
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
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

        fun copyToClipboard(context: Context, text: String) {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("狗头军师回复", text))
        }
    }
}
