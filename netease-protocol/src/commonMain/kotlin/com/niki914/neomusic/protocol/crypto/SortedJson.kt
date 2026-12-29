package com.niki914.neomusic.protocol.crypto

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

object SortedJson {
    fun encodeToString(element: JsonElement): String = buildString {
        appendElement(element)
    }

    private fun StringBuilder.appendElement(element: JsonElement) {
        when (element) {
            is JsonObject -> {
                append('{')
                val sortedKeys = element.keys.sorted()
                for (i in sortedKeys.indices) {
                    if (i > 0) append(',')
                    val key = sortedKeys[i]
                    append(JsonPrimitive(key).toString())
                    append(':')
                    appendElement(element.getValue(key))
                }
                append('}')
            }
            is JsonArray -> {
                append('[')
                for (i in element.indices) {
                    if (i > 0) append(',')
                    appendElement(element[i])
                }
                append(']')
            }
            is JsonNull -> append("null")
            is JsonPrimitive -> append(element.toString())
        }
    }
}
