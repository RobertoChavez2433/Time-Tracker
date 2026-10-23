package com.robertochavez.timetracker.core.sync

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** Receiver v1: sorted ASCII schema keys, UTF-8 Unicode, no optional whitespace.
 * Tracker quantities are integer minutes/counts; decimal miles stay strings.
 */
internal object ReceiverJson {
    fun canonical(value: Any?): String = when (value) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> value.keys().asSequence().toList().sortedWith(::compareKeys)
            .joinToString(",", "{", "}") { key -> quote(key) + ":" + canonical(value.get(key)) }
        is JSONArray -> (0 until value.length()).joinToString(",", "[", "]") { canonical(value.get(it)) }
        is String -> quote(value)
        is Boolean -> value.toString()
        is Byte, is Short, is Int, is Long -> value.toString()
        else -> error("Tracker payload requires integer JSON numbers or decimal strings")
    }

    fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun compareKeys(left: String, right: String): Int {
        val a = left.codePoints().toArray()
        val b = right.codePoints().toArray()
        for (index in 0 until minOf(a.size, b.size)) {
            if (a[index] != b[index]) return a[index].compareTo(b[index])
        }
        return a.size.compareTo(b.size)
    }

    private fun quote(value: String): String = buildString {
        append('"')
        value.forEach { character ->
            append(
                when (character) {
                    '"' -> "\\\""
                    '\\' -> "\\\\"
                    '\b' -> "\\b"
                    '\u000C' -> "\\f"
                    '\n' -> "\\n"
                    '\r' -> "\\r"
                    '\t' -> "\\t"
                    else -> if (character.code < 32) "\\u%04x".format(character.code) else character.toString()
                },
            )
        }
        append('"')
    }
}
