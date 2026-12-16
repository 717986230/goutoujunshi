package com.goutoujunshi.android.ai

import android.content.Context
import com.goutoujunshi.android.data.AppSettings
import com.goutoujunshi.android.data.MemoryStore
import com.goutoujunshi.android.model.AdvisorResult
import com.goutoujunshi.android.model.ChatSnapshot
import com.goutoujunshi.android.model.ReplyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class AdvisorEngine(
    private val context: Context,
    private val settings: AppSettings,
    private val memoryStore: MemoryStore
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun analyze(
        snapshot: ChatSnapshot,
        scenarioId: String,
        extraInstruction: String = "",
        explicitContactId: String? = null
    ): Result<AdvisorResult> = withContext(Dispatchers.IO) {
        val apiKey = settings.apiKey.trim()
        val baseUrl = settings.apiBaseUrl.trim().trimEnd('/')
        val model = settings.modelName.trim()

        if (apiKey.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("请先在「模型设置」中填写 API Key"))
        }
        if (baseUrl.isEmpty() || model.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("请先在「模型设置」中配置接口地址和模型名称"))
        }

        val pack = KnowledgePackLoader.load(context)
        val scenario = pack.scenarios.firstOrNull { it.id == scenarioId } ?: pack.scenarios.first()
        val memoryContext = memoryStore.buildContextForPartner(snapshot.partnerName, explicitContactId)

        val systemPrompt = buildSystemPrompt(pack.corePrompt, scenario.label, scenario.guidance)
        val userPrompt = buildUserPrompt(snapshot, scenario.label, memoryContext, extraInstruction)

        val endpoint = if (baseUrl.endsWith("/chat/completions")) {
            baseUrl
        } else {
            "$baseUrl/chat/completions"
        }

        val payload = JSONObject().apply {
            put("model", model)
            put("temperature", 0.7)
            put(
                "messages",
                JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", systemPrompt))
                    put(JSONObject().put("role", "user").put("content", userPrompt))
                }
            )
        }

        val request = Request.Builder()
            .url(endpoint)
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val bodyText = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val hint = bodyText.take(240).ifBlank { response.message }
                    return@withContext Result.failure(
                        IOException("模型接口返回 HTTP ${response.code}：$hint")
                    )
                }
                val content = extractAssistantContent(bodyText)
                val parsed = parseAdvisorJson(content)
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = settings.apiKey.trim()
        val baseUrl = settings.apiBaseUrl.trim().trimEnd('/')
        val model = settings.modelName.trim()
        if (apiKey.isEmpty() || baseUrl.isEmpty() || model.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("请先完整填写接口地址、模型名和 API Key"))
        }
        val endpoint = if (baseUrl.endsWith("/chat/completions")) baseUrl else "$baseUrl/chat/completions"
        val payload = JSONObject().apply {
            put("model", model)
            put("max_tokens", 32)
            put(
                "messages",
                JSONArray().apply {
                    put(JSONObject().put("role", "user").put("content", "回复“连接成功”四个字即可。"))
                }
            )
        }
        val request = Request.Builder()
            .url(endpoint)
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val bodyText = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IOException("HTTP ${response.code}: ${bodyText.take(200)}")
                    )
                }
                val content = extractAssistantContent(bodyText)
                Result.success(content.ifBlank { "连接成功" })
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun buildSystemPrompt(corePrompt: String, scenarioLabel: String, guidance: String): String {
        return """
            你是运行在手机悬浮窗里的「狗头军师」AI 恋爱军师，请严格遵守以下核心规则与安全边界：
            $corePrompt

            当前场景：$scenarioLabel
            用户主动度偏好：${settings.proactivePreference}

            按需参考指南：
            $guidance

            输出格式要求（极其重要）：
            你必须只输出一个合法 JSON 对象，不要包含任何 Markdown 代码块标记或额外解释文字。JSON 字段必须严格如下：
            {
              "emotion_grounding": "1-2句情绪落地与当下局势定性",
              "facts_summary": "一句话区分已知事实与未知/推测，不读心",
              "primary_recommendation": "首选策略和简短理由",
              "timing": "建议发送时机（如：现在直接回 / 隔20分钟再回）",
              "replies": [
                {"style": "steady", "label": "稳健", "text": "可直接发送的自然口语回复", "intent": "本句主动作"},
                {"style": "flirt", "label": "会撩/策略", "text": "可直接发送的自然口语回复", "intent": "本句主动作"},
                {"style": "firm", "label": "强势/边界", "text": "可直接发送的清醒边界回复", "intent": "本句主动作"}
              ],
              "follow_up_positive": "对方积极回应时下一步怎么接",
              "follow_up_ambiguous": "对方含糊/敷衍时怎么处理",
              "follow_up_no_reply": "对方不回时的观察窗口或停止条件",
              "suggested_memory_note": "可选，一句话精简事实/假设用于记录进展，无则留空字符串"
            }

            回复必须像真人微信/QQ打字，简短自然、不油腻、每条只承载一个主动作，可直接发送。
        """.trimIndent()
    }

    private fun buildUserPrompt(
        snapshot: ChatSnapshot,
        scenarioLabel: String,
        memoryContext: String,
        extraInstruction: String
    ): String {
        val transcript = snapshot.toFormattedTranscript().ifBlank { "（当前窗口未识别到明显文字气泡）" }
        val draftLine = if (snapshot.draftInput.isNotBlank()) {
            "\n用户输入框里已打但未发的草稿：${snapshot.draftInput}"
        } else {
            ""
        }
        val extraLine = if (extraInstruction.isNotBlank()) {
            "\n用户额外补充要求：$extraInstruction"
        } else {
            ""
        }
        return """
            聊天软件：${snapshot.appName}
            识别到的对象昵称：${snapshot.partnerName.ifBlank { "未识别" }}
            当前目标场景：$scenarioLabel

            $memoryContext

            当前聊天窗口最近消息（按屏幕左右位置自动区分「对方」和「我」）：
            $transcript$draftLine$extraLine

            请按严格 JSON 格式给出分析和 3 条可直接发送的回复。
        """.trimIndent()
    }

    private fun extractAssistantContent(responseBody: String): String {
        val root = JSONObject(responseBody)
        val choices = root.optJSONArray("choices") ?: return ""
        if (choices.length() == 0) return ""
        val message = choices.getJSONObject(0).optJSONObject("message") ?: return ""
        return message.optString("content", "").trim()
    }

    internal fun parseAdvisorJson(rawContent: String): AdvisorResult {
        val cleaned = extractJsonObject(rawContent)
        return try {
            val obj = JSONObject(cleaned)
            val repliesArr = obj.optJSONArray("replies") ?: JSONArray()
            val replies = ArrayList<ReplyOption>()
            for (i in 0 until repliesArr.length()) {
                val item = repliesArr.optJSONObject(i) ?: continue
                val text = item.optString("text", "").trim()
                if (text.isNotEmpty()) {
                    replies.add(
                        ReplyOption(
                            style = item.optString("style", "steady"),
                            label = item.optString("label", "建议${i + 1}"),
                            text = text,
                            intent = item.optString("intent", "")
                        )
                    )
                }
            }
            if (replies.isEmpty()) {
                replies.add(
                    ReplyOption(
                        style = "steady",
                        label = "建议回复",
                        text = rawContent.take(180),
                        intent = "直接参考"
                    )
                )
            }
            AdvisorResult(
                emotionGrounding = obj.optString("emotion_grounding", ""),
                factsSummary = obj.optString("facts_summary", ""),
                primaryRecommendation = obj.optString("primary_recommendation", ""),
                timing = obj.optString("timing", "看当下节奏回复即可"),
                replies = replies,
                followUpPositive = obj.optString("follow_up_positive", ""),
                followUpAmbiguous = obj.optString("follow_up_ambiguous", ""),
                followUpNoReply = obj.optString("follow_up_no_reply", ""),
                suggestedMemoryNote = obj.optString("suggested_memory_note", "")
            )
        } catch (_: Exception) {
            AdvisorResult(
                emotionGrounding = "模型返回了非标准 JSON，以下为原始内容：",
                factsSummary = "",
                primaryRecommendation = "",
                timing = "",
                replies = listOf(
                    ReplyOption(
                        style = "steady",
                        label = "军师回复",
                        text = rawContent.trim(),
                        intent = "原始输出"
                    )
                ),
                followUpPositive = "",
                followUpAmbiguous = "",
                followUpNoReply = ""
            )
        }
    }

    private fun extractJsonObject(text: String): String {
        val trimmed = text.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        return if (start >= 0 && end > start) trimmed.substring(start, end + 1) else trimmed
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
