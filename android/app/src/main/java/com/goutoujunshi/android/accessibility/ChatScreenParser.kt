package com.goutoujunshi.android.accessibility

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.goutoujunshi.android.model.ChatMessage
import com.goutoujunshi.android.model.ChatSnapshot
import com.goutoujunshi.android.model.Speaker
import com.goutoujunshi.android.model.SupportedApps

/**
 * Generic geometry-based parser for mainstream Android chat apps
 * (WeChat, QQ, TIM, Soul, Tantan, Momo, Xiaohongshu, Douyin, etc.).
 *
 * Uses screen bounding boxes instead of fragile obfuscated view IDs:
 * - Top bar (5%..14% height) -> chat partner name
 * - Middle area (14%..84% height) -> chat bubbles, left = OTHER, right = ME, center = SYSTEM/TIME
 * - Bottom EditText -> current draft input
 */
object ChatScreenParser {

    private val UI_NOISE_EXACT = setOf(
        "发送", "按住 说话", "按住说话", "语音", "表情", "更多功能按钮，已折叠",
        "切换到键盘", "切换到按住说话", "返回", "聊天信息", "更多", "拍摄",
        "相册", "视频通话", "位置", "红包", "转账", "文件", "名片", "收藏",
        "微信", "通讯录", "发现", "我", "消息", "联系人", "动态", "频道",
        "对方正在输入...", "对方正在输入", "正在输入...", "发消息", "加好友"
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
        val isEditable: Boolean
    )

    fun parse(
        root: AccessibilityNodeInfo?,
        packageName: String,
        screenWidth: Int,
        screenHeight: Int
    ): ChatSnapshot {
        val appName = SupportedApps.displayNameFor(packageName)
        if (root == null || screenWidth <= 0 || screenHeight <= 0) {
            return ChatSnapshot(
                packageName = packageName,
                appName = appName,
                partnerName = "",
                messages = emptyList()
            )
        }

        val collected = ArrayList<TextNode>(128)
        collectNodes(root, collected, depth = 0)

        val topBarMinY = (screenHeight * 0.03f).toInt()
        val topBarMaxY = (screenHeight * 0.145f).toInt()
        val contentMinY = (screenHeight * 0.135f).toInt()
        val contentMaxY = (screenHeight * 0.855f).toInt()

        // 1. Extract draft input from bottom EditText
        val draftInput = collected
            .filter { it.isEditable && it.rect.centerY() >= (screenHeight * 0.60f).toInt() }
            .maxByOrNull { it.rect.bottom }
            ?.text
            .orEmpty()

        // 2. Extract chat partner name from top bar
        val partnerName = extractPartnerName(collected, screenWidth, topBarMinY, topBarMaxY)

        // 3. Extract chat bubbles in middle region
        val rawBubbles = collected
            .filter { node ->
                !node.isEditable &&
                    node.rect.width() > 0 &&
                    node.rect.height() > 0 &&
                    node.rect.top >= contentMinY &&
                    node.rect.bottom <= contentMaxY &&
                    isValidMessageText(node.text)
            }
            .sortedWith(compareBy<TextNode>({ it.rect.top }, { it.rect.left }))

        val messages = ArrayList<ChatMessage>()
        val seenKeys = HashSet<String>()

        for (node in rawBubbles) {
            // Skip duplicate text at nearly the same vertical position
            val dedupeKey = "${node.rect.top / 24}:${node.text}"
            if (!seenKeys.add(dedupeKey)) continue

            val speaker = classifySpeaker(node, screenWidth)
            // Merge adjacent lines from the same speaker if they belong to the same bubble cluster
            val prev = messages.lastOrNull()
            if (prev != null &&
                prev.speaker == speaker &&
                speaker != Speaker.SYSTEM &&
                kotlin.math.abs(node.rect.top - prev.topPx) < 75 &&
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

        // Keep the latest 20 messages to stay focused and fast
        val recent = if (messages.size > 20) messages.takeLast(20) else messages

        return ChatSnapshot(
            packageName = packageName,
            appName = appName,
            partnerName = partnerName,
            messages = recent,
            draftInput = draftInput
        )
    }

    private fun extractPartnerName(
        nodes: List<TextNode>,
        screenWidth: Int,
        minY: Int,
        maxY: Int
    ): String {
        val candidates = nodes.filter { node ->
            !node.isEditable &&
                node.rect.top >= minY &&
                node.rect.bottom <= maxY &&
                node.rect.centerX() in (screenWidth * 0.14f).toInt()..(screenWidth * 0.86f).toInt() &&
                node.text.length in 1..28 &&
                !UI_NOISE_EXACT.contains(node.text) &&
                !PURE_NUMBER_OR_BADGE.matches(node.text) &&
                !TIME_HINT_REGEX.matches(node.text)
        }
        // Prefer the title closest to horizontal center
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
            text.contains("以上是打招呼的内容")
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

        // Right-aligned bubbles belong to ME; left-aligned bubbles belong to OTHER.
        // Wide multi-line bubbles have a slight right offset for ME (avatar on right) vs left offset for OTHER (avatar on left).
        val leftMargin = leftRatio
        val rightMargin = 1f - rightRatio
        return if (rightMargin + 0.03f < leftMargin) {
            Speaker.ME
        } else {
            Speaker.OTHER
        }
    }

    private fun isValidMessageText(text: String): Boolean {
        if (text.isBlank()) return false
        if (UI_NOISE_EXACT.contains(text)) return false
        if (PURE_NUMBER_OR_BADGE.matches(text)) return false
        if (text.length == 1 && !text[0].isLetterOrDigit() && text[0].code < 128) return false
        return true
    }

    private fun collectNodes(
        node: AccessibilityNodeInfo,
        out: MutableList<TextNode>,
        depth: Int
    ) {
        if (depth > 30 || out.size > 400) return
        if (!node.isVisibleToUser) return

        val className = node.className?.toString().orEmpty()
        val rawText = node.text?.toString()?.trim().orEmpty()
        val contentDesc = node.contentDescription?.toString()?.trim().orEmpty()
        val isEditable = node.isEditable || className.contains("EditText", ignoreCase = true)

        val candidateText = when {
            rawText.isNotEmpty() -> rawText
            // Some chat apps expose stickers/voice duration only in contentDescription
            contentDesc.isNotEmpty() &&
                (contentDesc.startsWith("[") || contentDesc.contains("语音") || contentDesc.contains("图片")) -> contentDesc
            else -> ""
        }

        if (candidateText.isNotEmpty() || isEditable) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.width() > 0 && rect.height() > 0) {
                out.add(
                    TextNode(
                        text = candidateText,
                        rect = rect,
                        className = className,
                        isEditable = isEditable
                    )
                )
            }
        }

        val count = node.childCount
        for (i in 0 until count) {
            val child = node.getChild(i) ?: continue
            collectNodes(child, out, depth + 1)
        }
    }
}
