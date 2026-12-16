package com.goutoujunshi.android.model

enum class Speaker(val label: String) {
    OTHER("对方"),
    ME("我"),
    SYSTEM("时间/提示")
}

data class ChatMessage(
    val speaker: Speaker,
    val text: String,
    val topPx: Int = 0
)

data class ChatSnapshot(
    val packageName: String,
    val appName: String,
    val partnerName: String,
    val messages: List<ChatMessage>,
    val draftInput: String = "",
    val capturedAtMillis: Long = System.currentTimeMillis()
) {
    fun toFormattedTranscript(): String {
        if (messages.isEmpty()) return ""
        return messages.joinToString("\n") { msg ->
            when (msg.speaker) {
                Speaker.OTHER -> "${partnerName.ifBlank { "对方" }}：${msg.text}"
                Speaker.ME -> "我：${msg.text}"
                Speaker.SYSTEM -> "[${msg.text}]"
            }
        }
    }
}

data class ReplyOption(
    val style: String,
    val label: String,
    val text: String,
    val intent: String
)

data class AdvisorResult(
    val emotionGrounding: String,
    val factsSummary: String,
    val primaryRecommendation: String,
    val timing: String,
    val replies: List<ReplyOption>,
    val followUpPositive: String,
    val followUpAmbiguous: String,
    val followUpNoReply: String,
    val suggestedMemoryNote: String = ""
)

data class ScenarioMeta(
    val id: String,
    val label: String,
    val description: String,
    val guidance: String
)

data class KnowledgePack(
    val version: Int,
    val corePrompt: String,
    val scenarios: List<ScenarioMeta>
)

data class UserProfile(
    val mbti: String = "",
    val score: String = "",
    val strengths: String = "",
    val weaknesses: String = ""
)

data class ContactProfile(
    val id: String,
    val name: String,
    val mbti: String = "",
    val score: String = "",
    val relationshipStage: String = "",
    val goal: String = "",
    val notes: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)

data class MemoryEvent(
    val id: String,
    val subjectId: String,
    val scope: String, // "event" or "hypothesis"
    val content: String,
    val sourceType: String,
    val confidence: String,
    val createdAt: Long = System.currentTimeMillis()
)

data class SupportedChatApp(
    val packageName: String,
    val displayName: String,
    val defaultEnabled: Boolean = true
)

object SupportedApps {
    val ALL: List<SupportedChatApp> = listOf(
        SupportedChatApp("com.tencent.mm", "微信", true),
        SupportedChatApp("com.tencent.mobileqq", "QQ", true),
        SupportedChatApp("com.tencent.tim", "TIM", true),
        SupportedChatApp("cn.soulapp.android", "Soul", true),
        SupportedChatApp("com.p1.mobile.putong", "探探", true),
        SupportedChatApp("com.immomo.momo", "陌陌", true),
        SupportedChatApp("com.xingin.xhs", "小红书", true),
        SupportedChatApp("com.ss.android.ugc.aweme", "抖音", true),
        SupportedChatApp("com.tencent.wework", "企业微信", true),
        SupportedChatApp("com.alibaba.android.rimet", "钉钉", true),
        SupportedChatApp("com.ss.android.lark", "飞书", true),
        SupportedChatApp("org.telegram.messenger", "Telegram", true),
        SupportedChatApp("com.whatsapp", "WhatsApp", true)
    )

    fun displayNameFor(packageName: String): String {
        return ALL.firstOrNull { it.packageName == packageName }?.displayName ?: packageName
    }
}
