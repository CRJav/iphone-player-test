package com.nuvio.app.features.sharing

import com.nuvio.app.features.livetv.sports.SportsSettings
import kotlinx.serialization.json.*

/** Field-level access to an owner's typed values, including JSON-backed settings sections. */
internal object SharingSnapshot {
    fun read(root:JsonElement?,field:SharingField):JsonElement?=readMany(root,listOf(field))[field.id]
    fun readMany(root:JsonElement?,fields:List<SharingField>):Map<String,JsonElement> {
        if(root==null || fields.isEmpty()) return emptyMap()
        if(fields.first().path.isEmpty()) return fields.associate { it.id to root }
        val entry=root.jsonObject
        require(entry["t"]?.jsonPrimitive?.content=="str") { "The saved settings have an unexpected type." }
        val text=entry["v"]?.jsonPrimitive?.content.orEmpty()
        val tree=if(text.isBlank()) JsonObject(emptyMap()) else Json.parseToJsonElement(text).jsonObject
        return fields.mapNotNull { field -> (SharingJson.read(tree,field.path) ?: quietTimeOfBefore(tree,field))?.let { field.id to JsonObject(mapOf("t" to JsonPrimitive("json"),"v" to it)) } }.toMap()
    }
    fun patch(root: JsonElement?, fields: List<SharingField>, values: Map<String, JsonElement>): JsonElement? {
        require(fields.isNotEmpty())
        if (fields.first().path.isEmpty()) {
            require(fields.size == 1)
            return values[fields.single().id]
        }
        val text = (root as? JsonObject)?.get("v")?.jsonPrimitive?.content.orEmpty()
        var tree = if (text.isBlank()) JsonObject(emptyMap()) else Json.parseToJsonElement(text).jsonObject
        for (field in fields) {
            val value = values[field.id] as? JsonObject
            require(value == null || value["t"]?.jsonPrimitive?.content == "json")
            tree = SharingJson.patch(tree, field.path, value?.get("v"))
            if (field.id == QUIET_TIME) tree = SharingJson.patch(tree, listOf(SportsSettings.OLD_FOLLOW_QUIET_KEY), null)
        }
        return if (tree.isEmpty()) null else JsonObject(mapOf("t" to JsonPrimitive("str"), "v" to JsonPrimitive(tree.toString())))
    }
    private const val QUIET_TIME = "live/sports#followQuietMinutes"
    /** Follow the action's quiet time was a switch first: settings saved then still give their minutes. */
    private fun quietTimeOfBefore(tree:JsonObject,field:SharingField):JsonElement? =
        if(field.id!=QUIET_TIME) null
        else (tree[SportsSettings.OLD_FOLLOW_QUIET_KEY] as? JsonPrimitive)?.booleanOrNull?.let { JsonPrimitive(SportsSettings.followQuietMinutesOf(it)) }
    fun valid(value: JsonElement): Boolean {
        val entry = value as? JsonObject ?: return false
        val v = entry["v"] ?: return false
        return when ((entry["t"] as? JsonPrimitive)?.content) {
            "b" -> v is JsonPrimitive && !v.isString && v.booleanOrNull != null
            "i" -> v is JsonPrimitive && !v.isString && v.intOrNull != null
            "l" -> v is JsonPrimitive && !v.isString && v.longOrNull != null
            "f", "d" -> v is JsonPrimitive && !v.isString && v.doubleOrNull?.isFinite() == true
            "str" -> v is JsonPrimitive && v.isString
            "s" -> v is JsonArray && v.all { it is JsonPrimitive && it.isString }
            "json" -> true
            else -> false
        }
    }
}
