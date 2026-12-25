package me.rerere.rikkahub.data.trpg.runtime

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal object TrpgPublicStateView {
    private val publicStateKeys = setOf(
        "schemaVersion",
        "rulesetId",
        "rulesetVersion",
        "playNo",
        "locationId",
        "activeChapterId",
        "hp",
        "mp",
        "san",
        "terminal",
    )

    fun project(stateJson: String): String {
        val state = TrpgJson.parse(stateJson) as? JsonObject
            ?: throw TrpgRuntimeException("FAILED_RULE")
        val projected = state.filterKeys { it in publicStateKeys }.toMutableMap()
        projected["inventory"] = visibleObjects(state["inventory"], "quantity" to "positive")
        projected["equipment"] = visibleObjects(state["equipment"], "equipped" to "true")
        projected["quests"] = visibleObjects(state["quests"], "status" to "not-hidden")
        projected["clues"] = visibleObjects(state["clues"], "status" to "revealed")
        projected["npcs"] = visibleObjects(state["npcs"], "known" to "true")
        val knownTargets = ((projected["npcs"] as? JsonArray) ?: JsonArray(emptyList()))
            .mapNotNull { (it as? JsonObject)?.get("npcId")?.jsonPrimitive?.content }
            .toSet()
        projected["statuses"] = JsonArray(
            ((state["statuses"] as? JsonArray) ?: JsonArray(emptyList())).filter { entry ->
                val targetId = (entry as? JsonObject)?.get("targetId")?.jsonPrimitive?.content
                targetId != null && (targetId == "pc" || targetId == "player" || targetId in knownTargets)
            },
        )
        projected["chapterOutcomes"] = visibleObjects(state["chapterOutcomes"], "outcome" to "public")
        return TrpgJson.encode(JsonObject(projected))
    }

    private fun visibleObjects(
        value: JsonElement?,
        visibility: Pair<String, String>,
    ): JsonArray {
        val entries = (value as? JsonArray).orEmpty()
        return JsonArray(entries.mapNotNull { entry ->
            val item = entry as? JsonObject ?: return@mapNotNull null
            if (!isVisible(item, visibility)) return@mapNotNull null
            item
        })
    }

    private fun isVisible(item: JsonObject, visibility: Pair<String, String>): Boolean {
        val (key, rule) = visibility
        val element = item[key] ?: return false
        return when (rule) {
            "positive" -> element.jsonPrimitive.content.toIntOrNull()?.let { it > 0 } == true
            "true" -> element.jsonPrimitive.booleanOrNull == true
            "not-hidden" -> element.jsonPrimitive.content != "HIDDEN"
            "revealed" -> element.jsonPrimitive.content == "REVEALED"
            "public" -> element.jsonPrimitive.content in setOf("ACTIVE", "COMPLETED", "PARTIAL", "FAILED")
            else -> false
        }
    }
}
