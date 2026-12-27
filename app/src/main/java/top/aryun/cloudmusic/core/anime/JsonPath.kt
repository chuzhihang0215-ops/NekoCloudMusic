package top.aryun.cloudmusic.core.anime

import org.json.JSONArray
import org.json.JSONObject

/** 只实现 KazumiRules 用到的 JSONPath 子集：字段、数组下标、[*] 和引号 key。 */
object JsonPath {
    private sealed interface Token {
        data class Field(val name: String) : Token
        data class Index(val index: Int) : Token
        data object Wildcard : Token
        data class Key(val name: String) : Token
    }

    fun read(document: Any?, path: String): List<Any?> {
        val trimmed = path.trim()
        if (trimmed == "$") return listOf(document)
        if (!trimmed.startsWith("$")) throw IllegalArgumentException("JSONPath 必须以 \$ 开头: $path")
        val tokens = parse(trimmed)
        var current: List<Any?> = listOf(document)
        for (token in tokens) {
            val next = ArrayList<Any?>()
            for (value in current) {
                when (token) {
                    is Token.Field -> {
                        if (value is JSONObject) {
                            val v = value.opt(token.name)
                            if (v != null && v !== JSONObject.NULL) next.add(v)
                        }
                    }
                    is Token.Key -> {
                        if (value is JSONObject) {
                            val v = value.opt(token.name)
                            if (v != null && v !== JSONObject.NULL) next.add(v)
                        }
                    }
                    is Token.Index -> {
                        if (value is JSONArray && token.index in 0 until value.length()) {
                            val v = value.opt(token.index)
                            if (v != null && v !== JSONObject.NULL) next.add(v)
                        }
                    }
                    Token.Wildcard -> {
                        when (value) {
                            is JSONArray -> for (i in 0 until value.length()) {
                                val v = value.opt(i)
                                if (v != null && v !== JSONObject.NULL) next.add(v)
                            }
                            is JSONObject -> {
                                val keys = value.keys()
                                while (keys.hasNext()) {
                                    val v = value.opt(keys.next())
                                    if (v != null && v !== JSONObject.NULL) next.add(v)
                                }
                            }
                        }
                    }
                }
            }
            current = next
        }
        return current
    }

    fun readFirst(document: Any?, path: String): Any? = read(document, path).firstOrNull()

    fun asString(value: Any?): String = when (value) {
        null -> ""
        is String -> value
        is Number -> {
            val d = value.toDouble()
            if (d.isFinite() && d == d.toLong().toDouble()) d.toLong().toString() else value.toString()
        }
        else -> value.toString()
    }

    private fun parse(path: String): List<Token> {
        val tokens = ArrayList<Token>()
        var i = 1
        while (i < path.length) {
            when (val c = path[i]) {
                '.' -> {
                    i++
                    val start = i
                    while (i < path.length && (path[i].isLetterOrDigit() || path[i] == '_' || path[i] == '-' || path[i] == '$')) i++
                    if (i == start) throw IllegalArgumentException("不支持的 JSONPath: $path")
                    tokens.add(Token.Field(path.substring(start, i)))
                }
                '[' -> {
                    val end = findBracketEnd(path, i)
                    val content = path.substring(i + 1, end).trim()
                    when {
                        content == "*" -> tokens.add(Token.Wildcard)
                        content.toIntOrNull() != null -> tokens.add(Token.Index(content.toInt()))
                        content.length >= 2 &&
                            ((content.startsWith("'") && content.endsWith("'")) ||
                                (content.startsWith("\"") && content.endsWith("\""))) -> {
                            tokens.add(Token.Key(content.substring(1, content.length - 1)))
                        }
                        else -> throw IllegalArgumentException("不支持的 JSONPath 片段: [$content]")
                    }
                    i = end + 1
                }
                else -> throw IllegalArgumentException("不支持的 JSONPath: $path")
            }
        }
        return tokens
    }

    private fun findBracketEnd(path: String, start: Int): Int {
        var quote: Char? = null
        var escaped = false
        for (i in start + 1 until path.length) {
            val c = path[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (c == '\\') {
                escaped = true
                continue
            }
            if (quote != null) {
                if (c == quote) quote = null
                continue
            }
            if (c == '\'' || c == '"') {
                quote = c
                continue
            }
            if (c == ']') return i
        }
        throw IllegalArgumentException("JSONPath 缺少 ]: $path")
    }
}
