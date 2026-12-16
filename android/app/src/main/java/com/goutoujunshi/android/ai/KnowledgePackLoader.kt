package com.goutoujunshi.android.ai

import android.content.Context
import com.goutoujunshi.android.model.KnowledgePack
import com.goutoujunshi.android.model.ScenarioMeta
import org.json.JSONObject

object KnowledgePackLoader {

    @Volatile
    private var cached: KnowledgePack? = null

    fun load(context: Context): KnowledgePack {
        cached?.let { return it }
        val jsonText = context.applicationContext.assets
            .open("knowledge_pack.json")
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }

        val root = JSONObject(jsonText)
        val version = root.optInt("version", 1)
        val corePrompt = root.optString("core_prompt", "")
        val scenariosObj = root.optJSONObject("scenarios") ?: JSONObject()

        val preferredOrder = listOf("reply", "flirt", "date", "conflict", "imbalance", "emotion")
        val scenarios = ArrayList<ScenarioMeta>()
        val seen = HashSet<String>()

        for (key in preferredOrder) {
            val item = scenariosObj.optJSONObject(key) ?: continue
            seen.add(key)
            scenarios.add(parseScenario(key, item))
        }
        val keys = scenariosObj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (seen.add(key)) {
                scenariosObj.optJSONObject(key)?.let { scenarios.add(parseScenario(key, it)) }
            }
        }

        return KnowledgePack(
            version = version,
            corePrompt = corePrompt,
            scenarios = scenarios
        ).also { cached = it }
    }

    private fun parseScenario(id: String, obj: JSONObject): ScenarioMeta {
        return ScenarioMeta(
            id = id,
            label = obj.optString("label", id),
            description = obj.optString("description", ""),
            guidance = obj.optString("guidance", "")
        )
    }
}
