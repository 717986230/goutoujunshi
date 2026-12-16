package com.goutoujunshi.android.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.goutoujunshi.android.model.ContactProfile
import com.goutoujunshi.android.model.MemoryEvent
import com.goutoujunshi.android.model.UserProfile
import java.util.UUID

/**
 * Local, bounded, consent-gated SQLite memory store mirroring scripts/memory_store.py.
 * Disabled by default until the user explicitly grants consent.
 */
class MemoryStore(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    null,
    DB_VERSION
) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS settings (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS contacts (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                mbti TEXT NOT NULL DEFAULT '',
                score TEXT NOT NULL DEFAULT '',
                relationship_stage TEXT NOT NULL DEFAULT '',
                goal TEXT NOT NULL DEFAULT '',
                notes TEXT NOT NULL DEFAULT '',
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS events (
                id TEXT PRIMARY KEY,
                subject_id TEXT NOT NULL,
                scope TEXT NOT NULL,
                content TEXT NOT NULL,
                source_type TEXT NOT NULL,
                confidence TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_events_subject ON events(subject_id, created_at DESC)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Initial version
    }

    fun isConsentEnabled(): Boolean = getSetting(KEY_CONSENT) == "true"

    fun setConsentEnabled(enabled: Boolean) {
        setSetting(KEY_CONSENT, if (enabled) "true" else "false")
    }

    fun isPaused(): Boolean = getSetting(KEY_PAUSED) == "true"

    fun setPaused(paused: Boolean) {
        setSetting(KEY_PAUSED, if (paused) "true" else "false")
    }

    fun isMemoryWritable(): Boolean = isConsentEnabled() && !isPaused()

    fun getUserProfile(): UserProfile {
        return UserProfile(
            mbti = getSetting("user_mbti"),
            score = getSetting("user_score"),
            strengths = getSetting("user_strengths"),
            weaknesses = getSetting("user_weaknesses")
        )
    }

    fun saveUserProfile(profile: UserProfile) {
        if (!isConsentEnabled()) return
        setSetting("user_mbti", profile.mbti.take(32))
        setSetting("user_score", profile.score.take(16))
        setSetting("user_strengths", profile.strengths.take(200))
        setSetting("user_weaknesses", profile.weaknesses.take(200))
    }

    fun listContacts(): List<ContactProfile> {
        val result = ArrayList<ContactProfile>()
        readableDatabase.query(
            "contacts",
            null,
            null,
            null,
            null,
            null,
            "updated_at DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(
                    ContactProfile(
                        id = cursor.getString(cursor.getColumnIndexOrThrow("id")),
                        name = cursor.getString(cursor.getColumnIndexOrThrow("name")),
                        mbti = cursor.getString(cursor.getColumnIndexOrThrow("mbti")),
                        score = cursor.getString(cursor.getColumnIndexOrThrow("score")),
                        relationshipStage = cursor.getString(cursor.getColumnIndexOrThrow("relationship_stage")),
                        goal = cursor.getString(cursor.getColumnIndexOrThrow("goal")),
                        notes = cursor.getString(cursor.getColumnIndexOrThrow("notes")),
                        updatedAt = cursor.getLong(cursor.getColumnIndexOrThrow("updated_at"))
                    )
                )
            }
        }
        return result
    }

    fun upsertContact(contact: ContactProfile): ContactProfile {
        val id = contact.id.ifBlank { UUID.randomUUID().toString() }
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("id", id)
            put("name", contact.name.trim().take(64))
            put("mbti", contact.mbti.trim().take(16))
            put("score", contact.score.trim().take(16))
            put("relationship_stage", contact.relationshipStage.trim().take(64))
            put("goal", contact.goal.trim().take(64))
            put("notes", contact.notes.trim().take(200))
            put("updated_at", now)
        }
        writableDatabase.insertWithOnConflict("contacts", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        return contact.copy(id = id, updatedAt = now)
    }

    fun deleteContact(contactId: String) {
        writableDatabase.delete("contacts", "id = ?", arrayOf(contactId))
        writableDatabase.delete("events", "subject_id = ?", arrayOf(contactId))
    }

    fun findContactByPartnerName(partnerName: String): ContactProfile? {
        val clean = partnerName.trim()
        if (clean.isEmpty()) return null
        val all = listContacts()
        return all.firstOrNull { it.name.equals(clean, ignoreCase = true) }
            ?: all.firstOrNull { clean.contains(it.name, ignoreCase = true) || it.name.contains(clean, ignoreCase = true) }
    }

    fun addEvent(
        subjectId: String,
        content: String,
        scope: String = "hypothesis",
        sourceType: String = "assistant_inference",
        confidence: String = "medium"
    ): Boolean {
        if (!isMemoryWritable()) return false
        val trimmed = content.trim().take(MAX_VALUE_CHARS)
        if (trimmed.isEmpty() || subjectId.isBlank()) return false

        val cv = ContentValues().apply {
            put("id", UUID.randomUUID().toString())
            put("subject_id", subjectId)
            put("scope", scope)
            put("content", trimmed)
            put("source_type", sourceType)
            put("confidence", confidence)
            put("created_at", System.currentTimeMillis())
        }
        writableDatabase.insert("events", null, cv)
        pruneEventsForSubject(subjectId)
        return true
    }

    fun listEvents(subjectId: String, limit: Int = 10): List<MemoryEvent> {
        val result = ArrayList<MemoryEvent>()
        readableDatabase.query(
            "events",
            null,
            "subject_id = ?",
            arrayOf(subjectId),
            null,
            null,
            "created_at DESC",
            limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(
                    MemoryEvent(
                        id = cursor.getString(cursor.getColumnIndexOrThrow("id")),
                        subjectId = cursor.getString(cursor.getColumnIndexOrThrow("subject_id")),
                        scope = cursor.getString(cursor.getColumnIndexOrThrow("scope")),
                        content = cursor.getString(cursor.getColumnIndexOrThrow("content")),
                        sourceType = cursor.getString(cursor.getColumnIndexOrThrow("source_type")),
                        confidence = cursor.getString(cursor.getColumnIndexOrThrow("confidence")),
                        createdAt = cursor.getLong(cursor.getColumnIndexOrThrow("created_at"))
                    )
                )
            }
        }
        return result
    }

    fun deleteLatestEvent(subjectId: String): Boolean {
        val latest = listEvents(subjectId, limit = 1).firstOrNull() ?: return false
        return writableDatabase.delete("events", "id = ?", arrayOf(latest.id)) > 0
    }

    fun wipeAll() {
        writableDatabase.delete("events", null, null)
        writableDatabase.delete("contacts", null, null)
        writableDatabase.delete("settings", null, null)
    }

    /**
     * Build a compact, bounded context snippet for the current chat partner only.
     */
    fun buildContextForPartner(partnerName: String, explicitContactId: String? = null): String {
        if (!isConsentEnabled()) {
            return "长期记忆状态：未开启（仅依据当前聊天内容分析，不虚构历史背景）。"
        }
        val sb = StringBuilder()
        val user = getUserProfile()
        val userParts = listOfNotNull(
            user.mbti.takeIf { it.isNotBlank() }?.let { "MBTI=$it" },
            user.score.takeIf { it.isNotBlank() }?.let { "主观自评=$it" },
            user.strengths.takeIf { it.isNotBlank() }?.let { "优势=$it" },
            user.weaknesses.takeIf { it.isNotBlank() }?.let { "短板=$it" }
        )
        if (userParts.isNotEmpty()) {
            sb.appendLine("【用户档案】${userParts.joinToString("；")}")
        }

        val contact = if (!explicitContactId.isNullOrBlank()) {
            listContacts().firstOrNull { it.id == explicitContactId }
        } else {
            findContactByPartnerName(partnerName)
        }

        if (contact != null) {
            val parts = listOfNotNull(
                "代号=${contact.name}",
                contact.mbti.takeIf { it.isNotBlank() }?.let { "MBTI=$it" },
                contact.score.takeIf { it.isNotBlank() }?.let { "主观评分=$it" },
                contact.relationshipStage.takeIf { it.isNotBlank() }?.let { "阶段=$it" },
                contact.goal.takeIf { it.isNotBlank() }?.let { "目标=$it" },
                contact.notes.takeIf { it.isNotBlank() }?.let { "备注=$it" }
            )
            sb.appendLine("【当前对象档案】${parts.joinToString("；")}")
            val events = listEvents(contact.id, limit = 6)
            if (events.isNotEmpty()) {
                sb.appendLine("【近期关键记录】")
                events.reversed().forEach { ev ->
                    val tag = if (ev.scope == "hypothesis") "推测/${ev.confidence}" else "事件"
                    sb.appendLine("- [$tag] ${ev.content}")
                }
            }
        } else {
            sb.appendLine("【当前对象档案】暂无匹配档案（当前窗口昵称：${partnerName.ifBlank { "未知" }}）。")
        }
        return sb.toString().trim()
    }

    private fun pruneEventsForSubject(subjectId: String) {
        writableDatabase.execSQL(
            """
            DELETE FROM events
            WHERE subject_id = ? AND id NOT IN (
                SELECT id FROM events WHERE subject_id = ? ORDER BY created_at DESC LIMIT $MAX_EVENTS_PER_SUBJECT
            )
            """.trimIndent(),
            arrayOf(subjectId, subjectId)
        )
    }

    private fun getSetting(key: String): String {
        readableDatabase.query(
            "settings",
            arrayOf("value"),
            "key = ?",
            arrayOf(key),
            null,
            null,
            null
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getString(0) else ""
        }
    }

    private fun setSetting(key: String, value: String) {
        val cv = ContentValues().apply {
            put("key", key)
            put("value", value)
        }
        writableDatabase.insertWithOnConflict("settings", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    companion object {
        private const val DB_NAME = "goutoujunshi_memory.db"
        private const val DB_VERSION = 1
        private const val KEY_CONSENT = "consent_enabled"
        private const val KEY_PAUSED = "paused"
        private const val MAX_VALUE_CHARS = 200
        private const val MAX_EVENTS_PER_SUBJECT = 20
    }
}
