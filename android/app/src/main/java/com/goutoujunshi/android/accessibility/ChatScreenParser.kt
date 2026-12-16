package com.goutoujunshi.android.accessibility

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.goutoujunshi.android.model.ChatMessage
import com.goutoujunshi.android.model.ChatSnapshot
import com.goutoujunshi.android.model.Speaker
import com.goutoujunshi.android.model.SupportedApps

/**
 * Chat screen parser for WeChat, QQ, TIM, Soul, Tantan, Xiaohongshu, Douyin, etc.
 *
 * Strategy:
 * 1. Extract partner name from the top bar and draft text from the bottom EditText.
 * 2. Prefer locating the main scrollable chat message list (RecyclerView / ListView)
 *    occupying the center of the screen so we ONLY read actual chat bubbles instead of
 *    toolbars, tab bars, or unrelated widgets.
 * 3. Never prune subtrees on `isVisibleToUser == false` (WeChat 8.0+ wrappers often
 *    report false while inner message TextViews have valid on-screen bounds).
 */
object ChatScreenParser {

    private val UI_NOISE_EXACT = setOf(
        "发送", "按住 说话", "按住说话", "语音", "表情", "更多功能按钮，已折叠",
        "更多功能按钮，已展开", "切换到键盘", "切换到按住说话", "切换到语音", "返回",
        "聊天信息", "更多", "拍摄", "相册", "视频通话", "语音通话", "位置", "红包",
        "转账", "文件", "名片", "收藏", "微信", "通讯录", "发现", "我", "消息",
        "联系人", "动态", "频道", "对方正在输入...", "对方正在输入", "正在输入...",
        "发消息", "加好友", "搜索", "群聊", "未读", "已读", "引用", "语音输入",
        "图片", "视频", "音乐", "小程序", "直播", "购物", "看一看", "搜一搜",
        "静音", "扬声器", "取消", "确定", "删除", "转发", "复制", "多选"
    )

    private val NOISE_CONTAINS = listOf(
        "的头像", "头像", "更多功能按钮", "切换到", "返回按钮", "菜单按钮"
    )

    private val PURE_NUMBER_OR_BADGE = Regex("""^\d{1,3}\+?$""")
    private val TITLE_UNREAD_SUFFIX = Regex("""\(\d+\+?\)$""")
    private val TIME_HINT_REGEX = Regex(
        """^((昨天|前天|星期[一二三四五六日天]|周[一二三四五六日天]|\d{1,2}月\d{1,2}日|\d{4}年\d{1,2}月\d{1,2}日)\s*)?(凌晨|早上|上午|中午|下午|晚上)?\s*\d{1,2}:\d{2}$"""
    )

    private data class TextNode(
        val text: String,
        val rect: Rect,
        val className: String,
        val isEditable: Boolean,
        val isButton: Boolean,
        val fromContentDesc: Boolean
    )

    data class ParseDebugInfo(
        val totalNodesVisited: Int,
        val textNodesFound: Int,
        val messageCount: Int,
        val usedListContainer: Boolean
    )

    data class ParseOutput(
        val snapshot: ChatSnapshot,
        val debug: ParseDebugInfo
    )

    fun parseWithDebug(
        root: AccessibilityNodeInfo?,
        packageName: String,
        screenWidth: Int,
        screenHeight: Int
    ): ParseOutput {
        val appName = SupportedApps.displayNameFor(packageName)
        if (root == null || screenWidth <= 0 || screenHeight <= 0) {
            return ParseOutput(
                snapshot = ChatSnapshot(
                    packageName = packageName,
                    appName = appName,
                    partnerName = "",
                    messages = emptyList()
                ),
                debug = ParseDebugInfo(0, 0, 0, false)
            )
        }

        // 1. Collect full-screen nodes for top bar partner name & bottom EditText
        val fullNodes = ArrayList<TextNode>(256)
        val visitedFull = IntArray(1)
        collectNodes(root, fullNodes, visitedFull, screenWidth, screenHeight, depth = 0)

        val topBarMinY = (screenHeight * 0.02f).toInt()
        val topBarMaxY = (screenHeight * 0.145f).toInt()

        val bottomEditNode = fullNodes
            .filter { it.isEditable && it.rect.centerY() >= (screenHeight * 0.45f).toInt() }
            .maxByOrNull { it.rect.bottom }

        val draftInput = bottomEditNode?.text.orEmpty()
        val partnerName = extractPartnerName(fullNodes, screenWidth, topBarMinY, topBarMaxY)

        // 2. Try to find the primary chat message list container (RecyclerView / ListView)
        val chatListNode = findPrimaryChatList(root, screenWidth, screenHeight)
        val usedListContainer = chatListNode != null

        val bubbleSourceNodes: List<TextNode>
        val contentMinY: Int
        val contentMaxY: Int

        if (chatListNode != null) {
            val listRect = Rect()
            runCatching { chatListNode.getBoundsInScreen(listRect) }
            contentMinY = listRect.top.coerceAtLeast((screenHeight * 0.08f).toInt())
            contentMaxY = if (bottomEditNode != null && bottomEditNode.rect.top > contentMinY + 80) {
                listRect.bottom.coerceAtMost(bottomEditNode.rect.top - 4)
            } else {
                listRect.bottom.coerceAtMost((screenHeight * 0.89f).toInt())
            }
            val listNodes = ArrayList<TextNode>(160)
            val listVisited = IntArray(1)
            collectNodes(chatListNode, listNodes, listVisited, screenWidth, screenHeight, depth = 0)
            bubbleSourceNodes = listNodes
        } else {
            contentMinY = (screenHeight * 0.13f).toInt()
            contentMaxY = if (bottomEditNode != null && bottomEditNode.rect.top > contentMinY + 80) {
                (bottomEditNode.rect.top - 4).coerceAtMost((screenHeight * 0.88f).toInt())
            } else {
                (screenHeight * 0.86f).toInt()
            }
            bubbleSourceNodes = fullNodes
        }

        // 3. Filter bubble text nodes strictly
        val rawBubbles = bubbleSourceNodes
            .filter { node ->
                !node.isEditable &&
                    !node.isButton &&
                    node.rect.width() > 0 &&
                    node.rect.height() > 0 &&
                    node.rect.centerY() in contentMinY..contentMaxY &&
                    // Filter out full-width thin divider/status banners
                    !(node.rect.width() > screenWidth * 0.92f && node.rect.height() < 55) &&
                    isValidMessageText(node.text, node.fromContentDesc)
            }
            .sortedWith(compareBy<TextNode>({ it.rect.top }, { it.rect.left }))

        val messages = ArrayList<ChatMessage>()
        val seenKeys = HashSet<String>()

        for (node in rawBubbles) {
            val dedupeKey = "${node.rect.top / 20}:${node.text}"
            if (!seenKeys.add(dedupeKey)) continue

            val speaker = classifySpeaker(node, screenWidth)
            val prev = messages.lastOrNull()
            if (prev != null &&
                prev.speaker == speaker &&
                speaker != Speaker.SYSTEM &&
                kotlin.math.abs(node.rect.top - prev.topPx) < 70 &&
                !prev.text.endsWith(node.text)
            ) {
                messages[messages.lastIndex] = prev.copy(
                    text = "${prev.text}\n${node.text}",
                    topPx = node.rect.bottom
                )
            } else {
                messages.add(
                    ChatMessage(
                        speaker = speaker,
                        text = node.text,
                        topPx = node.rect.bottom
                    )
                )
            }
        }

        val recent = if (messages.size > 20) messages.takeLast(20) else messages
        val snapshot = ChatSnapshot(
            packageName = packageName,
            appName = appName,
            partnerName = partnerName,
            messages = recent,
            draftInput = draftInput
        )
        return ParseOutput(
            snapshot = snapshot,
            debug = ParseDebugInfo(
                totalNodesVisited = visitedFull[0],
                textNodesFound = bubbleSourceNodes.size,
                messageCount = recent.size,
                usedListContainer = usedListContainer
            )
        )
    }

    fun parse(
        root: AccessibilityNodeInfo?,
        packageName: String,
        screenWidth: Int,
        screenHeight: Int
    ): ChatSnapshot = parseWithDebug(root, packageName, screenWidth, screenHeight).snapshot

    /**
     * Find the largest ON-SCREEN RecyclerView / ListView occupying the central chat region.
     * Critically skips off-screen sibling tabs (e.g. WeChat LauncherUI's hidden chat-list tab at x < 0).
     */
    private fun findPrimaryChatList(
        root: AccessibilityNodeInfo,
        screenWidth: Int,
        screenHeight: Int
    ): AccessibilityNodeInfo? {
        var bestNode: AccessibilityNodeInfo? = null
        var bestArea = 0L

        fun dfs(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > 45) return
            val rect = Rect()
            val hasBounds = runCatching { node.getBoundsInScreen(rect); true }.getOrDefault(false)
            // Skip entire subtrees that are completely off-screen (e.g. WeChat's slid-out home tabs)
            if (hasBounds && rect.width() > 0 && rect.height() > 0) {
                val completelyOffScreen = rect.right <= 0 ||
                    rect.left >= screenWidth ||
                    rect.bottom <= 0 ||
                    rect.top >= screenHeight
                if (completelyOffScreen) return
            }

            val cls = runCatching { node.className?.toString().orEmpty() }.getOrDefault("")
            val isList = cls.contains("RecyclerView", ignoreCase = true) ||
                cls.contains("ListView", ignoreCase = true)

            if (isList && hasBounds) {
                val visibleLeft = rect.left.coerceIn(0, screenWidth)
                val visibleRight = rect.right.coerceIn(0, screenWidth)
                val visibleTop = rect.top.coerceIn(0, screenHeight)
                val visibleBottom = rect.bottom.coerceIn(0, screenHeight)
                val visibleW = (visibleRight - visibleLeft).coerceAtLeast(0)
                val visibleH = (visibleBottom - visibleTop).coerceAtLeast(0)
                // Must be visibly on-screen, wide (>70% screen) and tall (>25% screen)
                if (visibleW >= screenWidth * 0.70f && visibleH >= screenHeight * 0.25f) {
                    val area = visibleW.toLong() * visibleH.toLong()
                    if (area >= bestArea) {
                        bestArea = area
                        bestNode = node
                    }
                }
            }

            val count = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until count) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                dfs(child, depth + 1)
            }
        }

        dfs(root, 0)
        return bestNode
    }

    private fun extractPartnerName(
        nodes: List<TextNode>,
        screenWidth: Int,
        minY: Int,
        maxY: Int
    ): String {
        val candidates = nodes.filter { node ->
            !node.isEditable &&
                !node.fromContentDesc &&
                node.rect.centerY() in minY..maxY &&
                node.rect.centerX() in (screenWidth * 0.12f).toInt()..(screenWidth * 0.88f).toInt() &&
                node.text.length in 1..28 &&
                !UI_NOISE_EXACT.contains(node.text) &&
                !PURE_NUMBER_OR_BADGE.matches(node.text) &&
                !TIME_HINT_REGEX.matches(node.text) &&
                NOISE_CONTAINS.none { node.text.contains(it) }
        }
        val best = candidates.minByOrNull { kotlin.math.abs(it.rect.centerX() - screenWidth / 2) }
        return best?.text
            ?.replace(TITLE_UNREAD_SUFFIX, "")
            ?.trim()
            .orEmpty()
    }

    private fun classifySpeaker(node: TextNode, screenWidth: Int): Speaker {
        val text = node.text
        if (TIME_HINT_REGEX.matches(text) ||
            text.contains("撤回了一条消息") ||
            text.contains("拍了拍") ||
            text.contains("以上是打招呼的内容") ||
            text.contains("你们已经是好友")
        ) {
            return Speaker.SYSTEM
        }

        val leftRatio = node.rect.left.toFloat() / screenWidth.toFloat()
        val rightRatio = node.rect.right.toFloat() / screenWidth.toFloat()
        val centerRatio = node.rect.centerX().toFloat() / screenWidth.toFloat()
        val widthRatio = node.rect.width().toFloat() / screenWidth.toFloat()

        // Narrow centered short hints (timestamps, system notices)
        if (widthRatio < 0.45f && centerRatio in 0.42f..0.58f && leftRatio > 0.25f && rightRatio < 0.75f) {
            return Speaker.SYSTEM
        }

        val leftMargin = leftRatio
        val rightMargin = 1f - rightRatio
        return if (rightMargin + 0.025f < leftMargin) {
            Speaker.ME
        } else {
            Speaker.OTHER
        }
    }

    private fun isValidMessageText(text: String, fromContentDesc: Boolean): Boolean {
        if (text.isBlank()) return false
        if (UI_NOISE_EXACT.contains(text)) return false
        if (PURE_NUMBER_OR_BADGE.matches(text)) return false
        if (NOISE_CONTAINS.any { text.contains(it) }) return false
        if (text.length == 1 && !text[0].isLetterOrDigit() && text[0].code < 128) return false
        // Only accept contentDescription when it looks like a real message / sticker / voice note
        if (fromContentDesc) {
            val looksLikeMediaOrBubble = text.startsWith("[") ||
                text.contains("语音") ||
                text.contains("秒") ||
                text.length >= 4
            if (!looksLikeMediaOrBubble) return false
        }
        return true
    }

    private fun collectNodes(
        node: AccessibilityNodeInfo,
        out: MutableList<TextNode>,
        visitedCounter: IntArray,
        screenWidth: Int,
        screenHeight: Int,
        depth: Int
    ) {
        if (depth > 65 || visitedCounter[0] > 8000 || out.size > 800) return
        visitedCounter[0]++

        val rect = Rect()
        val hasBounds = runCatching { node.getBoundsInScreen(rect); true }.getOrDefault(false)
        if (hasBounds && rect.width() > 0 && rect.height() > 0) {
            val completelyOffScreen = rect.right <= 0 ||
                rect.left >= screenWidth ||
                rect.bottom <= 0 ||
                rect.top >= screenHeight
            if (completelyOffScreen) return
        }

        val className = runCatching { node.className?.toString().orEmpty() }.getOrDefault("")
        val rawText = runCatching { node.text?.toString()?.trim().orEmpty() }.getOrDefault("")
        val contentDesc = runCatching { node.contentDescription?.toString()?.trim().orEmpty() }.getOrDefault("")
        val isEditable = runCatching {
            node.isEditable || className.contains("EditText", ignoreCase = true)
        }.getOrDefault(false)
        val isButton = className.endsWith(".Button") ||
            className.endsWith(".ImageButton") ||
            (className.endsWith(".ImageView") && rawText.isEmpty())

        val useDesc = rawText.isEmpty() && contentDesc.isNotEmpty() && !isButton
        val candidateText = if (rawText.isNotEmpty()) rawText else if (useDesc) contentDesc else ""

        if (candidateText.isNotEmpty() || isEditable) {
            val onScreen = hasBounds &&
                rect.width() > 0 &&
                rect.height() > 0 &&
                rect.right > 0 &&
                rect.left < screenWidth &&
                rect.bottom > 0 &&
                rect.top < screenHeight
            if (onScreen) {
                out.add(
                    TextNode(
                        text = candidateText,
                        rect = rect,
                        className = className,
                        isEditable = isEditable,
                        isButton = isButton,
                        fromContentDesc = useDesc
                    )
                )
            }
        }

        val count = runCatching { node.childCount }.getOrDefault(0)
        for (i in 0 until count) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            collectNodes(child, out, visitedCounter, screenWidth, screenHeight, depth + 1)
        }
    }
}
