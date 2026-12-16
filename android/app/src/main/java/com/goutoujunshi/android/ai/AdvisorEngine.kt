package com.goutoujunshi.android.ai

import android.content.Context
import com.goutoujunshi.android.data.AppSettings
import com.goutoujunshi.android.data.MemoryStore
import com.goutoujunshi.android.model.AdvisorResult
import com.goutoujunshi.android.model.ChatSnapshot
import com.goutoujunshi.android.model.ReplyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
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
    // Persistent HTTP/2 + keep-alive pool to eliminate repeated TLS handshakes between replies
    private val client = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(5, 5, TimeUnit.MINUTES))
        .retryOnConnectionFailure(true)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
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
            return@withContext Result.failure(IllegalStateException("请先在「设置」中填写 API Key"))
        }
        if (baseUrl.isEmpty() || model.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("请先在「设置」中配置接口地址和模型名称"))
        }

        val pack = KnowledgePackLoader.load(context)
        val scenario = pack.scenarios.firstOrNull { it.id == scenarioId } ?: pack.scenarios.first()
        val memoryContext = memoryStore.buildContextForPartner(snapshot.partnerName, explicitContactId)

        val systemPrompt = buildFastSystemPrompt(scenario.label, scenario.guidance)
        val userPrompt = buildFastUserPrompt(snapshot, scenario.label, memoryContext, extraInstruction)

        val endpoint = if (baseUrl.endsWith("/chat/completions")) {
            baseUrl
        } else {
            "$baseUrl/chat/completions"
        }

        val payload = JSONObject().apply {
            put("model", model)
            put("temperature", 0.65)
            put("max_tokens", 1024)
            // Gemini 2.5 models enable thinking by default, which slows replies and can consume all tokens.
            // Setting reasoning_effort = "none" on Google's OpenAI-compatible endpoint makes replies ~1s.
            if (model.contains("gemini-2.5", ignoreCase = true) ||
                baseUrl.contains("generativelanguage.googleapis.com", ignoreCase = true)
            ) {
                put("reasoning_effort", "none")
            }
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

        var lastError: Exception? = null
        val retryDelaysMs = longArrayOf(0L, 1000L, 2000L)
        for (attempt in retryDelaysMs.indices) {
            if (retryDelaysMs[attempt] > 0L) {
                kotlinx.coroutines.delay(retryDelaysMs[attempt])
            }
            try {
                client.newCall(request).execute().use { response ->
                    val bodyText = response.body?.string().orEmpty()
                    if (response.isSuccessful) {
                        val content = extractAssistantContent(bodyText)
                        if (content.isBlank()) {
                            lastError = IOException("模型返回了空内容，请点下方「立即重试」或切换非思考模型。")
                            return@use
                        }
                        val parsed = parseAdvisorJson(content)
                        return@withContext Result.success(parsed)
                    }
                    val retryable = response.code == 429 || response.code == 503 || response.code == 502
                    val hint = bodyText.take(200).ifBlank { response.message }
                    lastError = if (response.code == 503) {
                        IOException("模型服务器高峰拥堵 (HTTP 503)，已自动重试仍繁忙，请稍后再试或切换其他模型。\n详情：$hint")
                    } else {
                        IOException("模型接口返回 HTTP ${response.code}：$hint")
                    }
                    if (!retryable) {
                        return@withContext Result.failure(lastError!!)
                    }
                }
            } catch (e: Exception) {
                lastError = e
            }
        }
        Result.failure(lastError ?: IOException("请求失败，请检查网络连接"))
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
            put("max_tokens", 64)
            if (model.contains("gemini-2.5", ignoreCase = true) ||
                baseUrl.contains("generativelanguage.googleapis.com", ignoreCase = true)
            ) {
                put("reasoning_effort", "none")
            }
            put(
                "messages",
                JSONArray().apply {
                    put(JSONObject().put("role", "user").put("content", "回复“连接成功”四字。"))
                }
            )
        }
        val request = Request.Builder()
            .url(endpoint)
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val startMs = System.currentTimeMillis()
        try {
            client.newCall(request).execute().use { response ->
                val elapsed = System.currentTimeMillis() - startMs
                val bodyText = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IOException("HTTP ${response.code}: ${bodyText.take(200)}")
                    )
                }
                val content = extractAssistantContent(bodyText)
                Result.success("${content.ifBlank { "连接成功" }} (${elapsed}ms)")
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Compact, low-latency system prompt retaining SKILL.md principles and safety boundaries
     * while keeping total input tokens small for 1-2s mobile replies.
     */
    private fun buildFastSystemPrompt(scenarioLabel: String, guidance: String): String {
        val compactGuidance = guidance.take(520)
        return """
            你是手机悬浮窗里的「狗头军师」AI恋爱军师。
            核心原则：先接住情绪再分清事实，不读心、不油腻、不贬低操控、尊重边界与互惠；每条消息只承载一个主动作，像真人微信/QQ简短口语，可直接发送。
            场景：$scenarioLabel｜主动度：${settings.proactivePreference}
            参考要点：$compactGuidance

            只输出纯JSON（不要Markdown代码块），所有说明保持极简（每项≤22字，回复≤35字）：
            {"emotion_grounding":"1句局势/情绪","facts_summary":"1句事实vs未知","primary_recommendation":"1句首选与理由","timing":"发送时机","replies":[{"style":"steady","label":"稳健","text":"回复1","intent":"动作"},{"style":"flirt","label":"会撩","text":"回复2","intent":"动作"},{"style":"firm","label":"强势","text":"回复3","intent":"动作"}],"follow_up_positive":"积极接法","follow_up_ambiguous":"含糊处理","follow_up_no_reply":"不回止损","suggested_memory_note":""}
        """.trimIndent()
    }

    private fun buildFastUserPrompt(
        snapshot: ChatSnapshot,
        scenarioLabel: String,
        memoryContext: String,
        extraInstruction: String
    ): String {
        // Only send the latest 10 messages to keep TTFT fast
        val recentSnapshot = if (snapshot.messages.size > 10) {
            snapshot.copy(messages = snapshot.messages.takeLast(10))
        } else {
            snapshot
        }
        val transcript = recentSnapshot.toFormattedTranscript().ifBlank { "（无消息）" }
        val draftLine = if (snapshot.draftInput.isNotBlank()) "\n草稿：${snapshot.draftInput}" else ""
        val extraLine = if (extraInstruction.isNotBlank()) "\n补充：$extraInstruction" else ""
        val compactMem = if (memoryContext.startsWith("长期记忆状态：未开启")) "" else "\n$memoryContext"
        return """
            应用：${snapshot.appName}｜对象：${snapshot.partnerName.ifBlank { "对方" }}｜目标：$scenarioLabel$compactMem
            最近对话：
            $transcript$draftLine$extraLine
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
