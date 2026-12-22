package com.myAllVideoBrowser.updates

/**
 * Minimal strict RFC-8259 JSON parser and canonical encoder used by the Haoke client-update
 * verifier and persistence store. Works identically on Android API 24+ and pure JVM unit tests
 * without extra dependencies or Android `org.json` stub differences.
 *
 * Security properties:
 * - Rejects duplicate object keys (prevents parser-differential smuggling)
 * - Rejects trailing non-whitespace bytes
 * - Enforces nesting depth limit
 * - Preserves exact integer (Long) vs floating-point (Double) distinction
 */
internal object StrictJson {

    private const val MAX_DEPTH = 16

    fun parseObject(text: String): Map<String, Any?> {
        val value = parse(text)
        require(value is Map<*, *>) { "Root must be a JSON object" }
        @Suppress("UNCHECKED_CAST")
        return value as Map<String, Any?>
    }

    fun parse(text: String): Any? {
        val parser = Parser(text)
        val value = parser.parseValue(0)
        parser.skipWhitespace()
        require(parser.isAtEnd()) { "Trailing characters after JSON root" }
        return value
    }

    fun encode(value: Any?): String {
        val sb = StringBuilder()
        writeValue(value, sb)
        return sb.toString()
    }

    private fun writeValue(value: Any?, out: StringBuilder) {
        when (value) {
            null -> out.append("null")
            is Boolean -> out.append(if (value) "true" else "false")
            is Int -> out.append(value)
            is Long -> out.append(value)
            is Double -> {
                require(value.isFinite()) { "Non-finite JSON number" }
                out.append(value)
            }
            is String -> writeString(value, out)
            is List<*> -> {
                out.append('[')
                for (i in value.indices) {
                    if (i > 0) out.append(',')
                    writeValue(value[i], out)
                }
                out.append(']')
            }
            is Map<*, *> -> {
                out.append('{')
                val entries = value.entries.sortedBy { it.key.toString() }
                for (i in entries.indices) {
                    if (i > 0) out.append(',')
                    writeString(entries[i].key.toString(), out)
                    out.append(':')
                    writeValue(entries[i].value, out)
                }
                out.append('}')
            }
            else -> throw IllegalArgumentException("Unsupported JSON value type")
        }
    }

    private fun writeString(s: String, out: StringBuilder) {
        out.append('"')
        for (ch in s) {
            when (ch) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        out.append("\\u%04x".format(ch.code))
                    } else {
                        out.append(ch)
                    }
                }
            }
        }
        out.append('"')
    }

    private class Parser(private val s: String) {
        private var pos = 0

        fun isAtEnd(): Boolean = pos >= s.length

        fun skipWhitespace() {
            while (pos < s.length) {
                when (s[pos]) {
                    ' ', '\t', '\r', '\n' -> pos++
                    else -> return
                }
            }
        }

        fun parseValue(depth: Int): Any? {
            require(depth <= MAX_DEPTH) { "JSON nesting depth exceeded" }
            skipWhitespace()
            require(pos < s.length) { "Unexpected end of JSON" }
            return when (s[pos]) {
                '{' -> parseObject(depth + 1)
                '[' -> parseArray(depth + 1)
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected JSON token")
            }
        }

        private fun parseObject(depth: Int): Map<String, Any?> {
            pos++ // '{'
            skipWhitespace()
            val map = LinkedHashMap<String, Any?>()
            if (pos < s.length && s[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                require(pos < s.length && s[pos] == '"') { "Expected JSON object key" }
                val key = parseString()
                require(!map.containsKey(key)) { "Duplicate JSON object key" }
                skipWhitespace()
                require(pos < s.length && s[pos] == ':') { "Expected ':'" }
                pos++
                val value = parseValue(depth)
                map[key] = value
                skipWhitespace()
                require(pos < s.length) { "Unterminated JSON object" }
                when (s[pos]) {
                    ',' -> pos++
                    '}' -> { pos++; return map }
                    else -> throw IllegalArgumentException("Expected ',' or '}'")
                }
            }
        }

        private fun parseArray(depth: Int): List<Any?> {
            pos++ // '['
            skipWhitespace()
            val list = ArrayList<Any?>()
            if (pos < s.length && s[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue(depth))
                skipWhitespace()
                require(pos < s.length) { "Unterminated JSON array" }
                when (s[pos]) {
                    ',' -> pos++
                    ']' -> { pos++; return list }
                    else -> throw IllegalArgumentException("Expected ',' or ']'")
                }
            }
        }

        private fun parseString(): String {
            pos++ // '"'
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        require(pos < s.length) { "Unterminated escape" }
                        when (val esc = s[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                require(pos + 4 <= s.length) { "Truncated unicode escape" }
                                val hex = s.substring(pos, pos + 4)
                                require(hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                                    "Invalid unicode escape"
                                }
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Invalid escape character")
                        }
                    }
                    c.code < 0x20 -> throw IllegalArgumentException("Unescaped control character in string")
                    else -> sb.append(c)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun parseLiteral(expected: String, result: Any?): Any? {
            require(s.regionMatches(pos, expected, 0, expected.length)) { "Invalid literal" }
            pos += expected.length
            return result
        }

        private fun parseNumber(): Number {
            val start = pos
            if (s[pos] == '-') pos++
            require(pos < s.length && s[pos] in '0'..'9') { "Invalid number" }
            if (s[pos] == '0') {
                pos++
            } else {
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            var isFloat = false
            if (pos < s.length && s[pos] == '.') {
                isFloat = true
                pos++
                require(pos < s.length && s[pos] in '0'..'9') { "Invalid fraction" }
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) pos++
                require(pos < s.length && s[pos] in '0'..'9') { "Invalid exponent" }
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            val token = s.substring(start, pos)
            return if (isFloat) {
                token.toDouble().also { require(it.isFinite()) { "Non-finite JSON number" } }
            } else {
                token.toLong()
            }
        }
    }
}
