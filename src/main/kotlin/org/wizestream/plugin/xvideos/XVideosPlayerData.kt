/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.wizestream.plugin.xvideos

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import java.time.Duration
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Locale
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.schabi.newpipe.extractor.exceptions.ParsingException

/** Reads the site's literal player setters; no website JavaScript is evaluated. */
internal object XVideosPlayerData {
    private val setters = setOf(
        "setVideoTitle", "setVideoUrlLow", "setVideoUrlHigh", "setVideoHLS",
        "setThumbUrl", "setThumbUrl169", "setVideoDuration", "setUploaderName"
    )
    private val javascriptTypes = setOf(
        "", "text/javascript", "application/javascript", "application/ecmascript",
        "text/ecmascript", "module"
    )

    fun player(document: Document): Map<String, String> {
        val result = linkedMapOf<String, String>()
        for (script in document.select("script")) {
            if (script.attr("type").trim().lowercase(Locale.ROOT) !in javascriptTypes) continue
            val lexer = LiteralLexer(script.data())
            val window = ArrayDeque<Token>()
            while (true) {
                val token = lexer.next() ?: break
                window.addLast(token)
                while (window.size > 7) window.removeFirst()
                if (window.size >= 4) {
                    val prefixTokens = window.toList()
                    val prefix = prefixTokens.takeLast(4)
                    if (prefix[0].kind == Kind.IDENTIFIER && prefix[0].value == "html5player" &&
                        prefixTokens.getOrNull(prefixTokens.size - 5)?.value != "." &&
                        prefix[1].kind == Kind.OTHER && prefix[1].value == "." &&
                        prefix[2].kind == Kind.IDENTIFIER && prefix[2].value in setters &&
                        prefix[3].kind == Kind.OTHER && prefix[3].value == "("
                    ) prefix[2].value?.let(result::remove)
                }
                if (window.size < 6) continue
                val tokens = window.toList()
                val call = tokens.takeLast(6)
                val previous = tokens.getOrNull(tokens.size - 7)
                if (call[0].kind != Kind.IDENTIFIER || call[0].value != "html5player" ||
                    previous?.value in setOf(".", "?.") ||
                    call[1].kind != Kind.OTHER || call[1].value != "." || call[2].kind != Kind.IDENTIFIER ||
                    call[2].value !in setters || call[3].kind != Kind.OTHER || call[3].value != "(" ||
                    call[4].kind != Kind.STRING || call[5].kind != Kind.OTHER || call[5].value != ")"
                ) continue
                // An invalid literal must not revive an earlier value for the same setter.
                val method = call[2].value!!
                val value = call[4].value
                if (value == null) result.remove(method) else result[method] = value
            }
        }
        return result
    }

    /** Reads a named, literal JSON array declaration without evaluating page scripts. */
    fun literalArray(script: Element, name: String): JsonArray? {
        if (script.attr("type").trim().lowercase(Locale.ROOT) !in javascriptTypes ||
            script.hasAttr("src")
        ) return null
        val lexer = LiteralLexer(script.data())
        val window = ArrayDeque<Token>()
        var result: JsonArray? = null
        while (true) {
            val token = lexer.next() ?: break
            window.addLast(token)
            while (window.size > 4) window.removeFirst()
            if (window.size < 3) continue
            val tokens = window.toList()
            val declaration = tokens.takeLast(3)
            if (declaration[0].kind != Kind.IDENTIFIER || declaration[0].value !in setOf("var", "let", "const") ||
                tokens.getOrNull(tokens.size - 4)?.value == "." ||
                declaration[1].kind != Kind.IDENTIFIER || declaration[1].value != name ||
                declaration[2].kind != Kind.OTHER || declaration[2].value != "="
            ) continue
            val opening = lexer.next()
            if (opening?.kind != Kind.OTHER || opening.value != "[") {
                throw ParsingException("XVideos $name is not a literal array")
            }
            val value = lexer.readJsonArray()
            val next = lexer.next()
            if (next != null && (next.kind != Kind.OTHER || next.value != ";")) {
                throw ParsingException("XVideos $name contains an unsupported expression")
            }
            result = value
            window.clear()
        }
        return result
    }

    fun videoSchema(document: Document): JsonObject {
        fun find(value: Any?, depth: Int = 0): JsonObject? {
            if (depth > 12) return null
            return when (value) {
                is JsonObject -> {
                    val type = value["@type"]
                    if (type == "VideoObject" || type is List<*> && "VideoObject" in type) value
                    else find(value["@graph"], depth + 1)
                }
                is List<*> -> value.take(128).firstNotNullOfOrNull { find(it, depth + 1) }
                else -> null
            }
        }
        return document.select("script[type=application/ld+json]").take(32).firstNotNullOfOrNull {
            try { find(JsonParser.any().from(it.data())) } catch (_: Exception) { null }
        } ?: JsonObject()
    }

    fun count(value: String?): Long {
        val text = value.orEmpty().replace(",", "").replace("\u00a0", " ").trim()
        val match = Regex(
            "^([0-9]+(?:\\.[0-9]+)?)\\s*([kmb])?(?:\\s+(?:views?|subscribers?|videos?|likes?))?$",
            RegexOption.IGNORE_CASE
        ).matchEntire(text) ?: return -1L
        val number = match.groupValues[1].toDoubleOrNull() ?: return -1L
        val multiplier = when (match.groupValues[2].lowercase(Locale.ROOT)) {
            "k" -> 1_000.0
            "m" -> 1_000_000.0
            "b" -> 1_000_000_000.0
            else -> 1.0
        }
        return (number * multiplier).takeIf { it.isFinite() && it >= 0 && it < Long.MAX_VALUE.toDouble() }
            ?.toLong() ?: -1L
    }

    fun seconds(value: Any?): Long? {
        val text = (value as? String)?.replace("\u00a0", " ")?.trim().orEmpty()
        val number = when (value) {
            is Number -> value.toDouble()
            is String -> {
                text.toDoubleOrNull()
                    ?: try { Duration.parse(text).seconds.toDouble() } catch (_: Exception) { null }
                    ?: colonDuration(text)
                    ?: unitDuration(text)
            }
            else -> null
        }
        return number?.takeIf { it.isFinite() && it >= 0 && it < Long.MAX_VALUE / 1000.0 }?.toLong()
    }

    private fun colonDuration(value: String): Double? {
        if (!Regex("[0-9]{1,6}:[0-5][0-9](?::[0-5][0-9])?").matches(value)) return null
        return value.split(':').fold(0.0) { total, part -> total * 60 + part.toDouble() }
    }

    private fun unitDuration(value: String): Double? {
        val expression = Regex(
            "(?i)\\s*(?:(\\d+(?:\\.\\d+)?)\\s*(?:hours?|hrs?|h))?" +
                "\\s*(?:(\\d+(?:\\.\\d+)?)\\s*(?:minutes?|mins?|mn|m))?" +
                "\\s*(?:(\\d+(?:\\.\\d+)?)\\s*(?:seconds?|secs?|s))?\\s*"
        )
        val match = expression.matchEntire(value) ?: return null
        if (match.groupValues.drop(1).all(String::isEmpty)) return null
        return match.groupValues[1].toDoubleOrNull().orZero() * 3600 +
            match.groupValues[2].toDoubleOrNull().orZero() * 60 +
            match.groupValues[3].toDoubleOrNull().orZero()
    }

    private fun Double?.orZero(): Double = this ?: 0.0

    fun date(value: String?): OffsetDateTime? {
        if (value.isNullOrBlank()) return null
        return try {
            OffsetDateTime.parse(value)
        } catch (_: Exception) {
            try { LocalDate.parse(value).atStartOfDay().atOffset(ZoneOffset.UTC) } catch (_: Exception) { null }
        }
    }

    private enum class Kind { IDENTIFIER, STRING, OTHER }
    private data class Token(val kind: Kind, val value: String?)

    /**
     * A small lexical reader, not a JavaScript interpreter. Strings, comments, template
     * literals and regular expressions cannot inject a matching setter expression.
     */
    private class LiteralLexer(private val source: String) {
        private var position = 0
        private var expressionExpected = true
        private var previousValue: String? = null
        private val controlParentheses = ArrayDeque<Boolean>()

        fun next(): Token? {
            while (position < source.length) {
                val character = source[position]
                if (character.isWhitespace()) {
                    position++
                    continue
                }
                if (source.startsWith("//", position) || source.startsWith("<!--", position)) {
                    position = source.indexOf('\n', position).takeIf { it >= 0 } ?: source.length
                    continue
                }
                if (source.startsWith("/*", position)) {
                    position = source.indexOf("*/", position + 2).takeIf { it >= 0 }?.plus(2) ?: source.length
                    continue
                }
                val token = when {
                    character == '\'' || character == '"' -> Token(Kind.STRING, readString(character))
                    character == '\u0060' -> {
                        skipTemplate()
                        Token(Kind.OTHER, "template")
                    }
                    character == '/' && expressionExpected -> {
                        skipRegularExpression()
                        Token(Kind.OTHER, "regexp")
                    }
                    isIdentifierStart(character) -> {
                        val start = position++
                        while (source.getOrNull(position)?.let(::isIdentifierPart) == true) position++
                        Token(Kind.IDENTIFIER, source.substring(start, position))
                    }
                    character.isDigit() -> {
                        val start = position++
                        while (source.getOrNull(position)?.let { it.isLetterOrDigit() || it == '.' || it == '_' } == true) {
                            position++
                        }
                        Token(Kind.OTHER, source.substring(start, position))
                    }
                    else -> {
                        position++
                        Token(Kind.OTHER, character.toString())
                    }
                }
                val value = token.value
                expressionExpected = when {
                    token.kind == Kind.STRING -> false
                    value == "(" -> {
                        controlParentheses.addLast(previousValue in setOf("if", "while", "for", "with", "switch", "catch"))
                        true
                    }
                    value == ")" -> if (controlParentheses.isEmpty()) false else controlParentheses.removeLast()
                    value in setOf("]", "regexp", "template") -> false
                    value == "}" -> true
                    token.kind == Kind.IDENTIFIER -> value in setOf(
                        "return", "throw", "case", "delete", "void", "typeof", "yield", "await", "in", "instanceof", "else"
                    )
                    value?.firstOrNull()?.isDigit() == true -> false
                    else -> true
                }
                previousValue = value
                return token
            }
            return null
        }

        /** Called immediately after consuming '['; bound size and nesting before JSON parsing. */
        fun readJsonArray(): JsonArray {
            val start = position - 1
            val brackets = ArrayDeque<Char>().apply { addLast('[') }
            var quoted = false
            while (position < source.length) {
                if (position - start >= MAX_ARRAY_SIZE) throw ParsingException("XVideos related data exceeds the size limit")
                val character = source[position++]
                if (quoted) {
                    if (character == '\\') {
                        if (position < source.length) position++
                    } else if (character == '"') quoted = false
                    continue
                }
                when (character) {
                    '"' -> quoted = true
                    '[', '{' -> {
                        if (brackets.size >= 32) throw ParsingException("XVideos related data exceeds the nesting limit")
                        brackets.addLast(character)
                    }
                    ']', '}' -> {
                        val expected = if (character == ']') '[' else '{'
                        if (brackets.removeLast() != expected) throw ParsingException("Malformed XVideos related array")
                        if (brackets.isEmpty()) {
                            expressionExpected = false
                            previousValue = "]"
                            return try { JsonParser.array().from(source.substring(start, position)) }
                            catch (cause: com.grack.nanojson.JsonParserException) {
                                throw ParsingException("Malformed XVideos related array", cause)
                            }
                        }
                    }
                }
            }
            throw ParsingException("Incomplete XVideos related array")
        }

        private fun readString(quote: Char): String? {
            position++
            val result = StringBuilder()
            var valid = true
            while (position < source.length) {
                val character = source[position++]
                if (character == quote) return result.toString().takeIf { valid }
                if (character == '\r' || character == '\n' || character == '\u2028' || character == '\u2029') {
                    valid = false
                    continue
                }
                if (character != '\\') {
                    if (result.length < MAX_LITERAL_SIZE) result.append(character) else valid = false
                    continue
                }
                val escape = source.getOrNull(position++) ?: return null
                val decoded = when (escape) {
                    '\n' -> ""
                    '\r' -> {
                        if (source.getOrNull(position) == '\n') position++
                        ""
                    }
                    '\'', '"', '\\', '/' -> escape.toString()
                    'b' -> "\b"
                    'f' -> "\u000c"
                    'n' -> "\n"
                    'r' -> "\r"
                    't' -> "\t"
                    'v' -> "\u000b"
                    '0' -> if (source.getOrNull(position)?.isDigit() == true) null else "\u0000"
                    'x' -> readHex(2)?.toChar()?.toString()
                    'u' -> {
                        if (source.getOrNull(position) == '{') {
                            position++
                            val start = position
                            while (source.getOrNull(position)?.digitToIntOrNull(16) != null) position++
                            val codePoint = source.substring(start, position).takeIf { it.length in 1..6 }?.toIntOrNull(16)
                            if (source.getOrNull(position) == '}') {
                                position++
                                codePoint?.takeIf { it in 0..0x10ffff && it !in 0xd800..0xdfff }
                                    ?.let { String(Character.toChars(it)) }
                            } else null
                        } else readHex(4)?.toChar()?.toString()
                    }
                    in '1'..'9' -> null // Legacy octal escapes are deliberately unsupported.
                    else -> escape.toString()
                }
                if (decoded == null || result.length + decoded.length > MAX_LITERAL_SIZE) valid = false
                else result.append(decoded)
            }
            return null
        }

        private fun readHex(length: Int): Int? {
            val end = position + length
            if (end > source.length) {
                position = source.length
                return null
            }
            val text = source.substring(position, end)
            position = end
            return text.takeIf { it.all { digit -> digit.digitToIntOrNull(16) != null } }?.toIntOrNull(16)
        }

        private fun skipRegularExpression() {
            position++
            var characterClass = false
            while (position < source.length) {
                when (source[position++]) {
                    '\\' -> if (position < source.length) position++
                    '[' -> characterClass = true
                    ']' -> characterClass = false
                    '/' -> if (!characterClass) {
                        while (source.getOrNull(position)?.isLetter() == true) position++
                        return
                    }
                    '\n', '\r' -> return
                }
            }
        }

        private fun skipTemplate(depth: Int = 0) {
            if (depth > 16) {
                position = source.length
                return
            }
            position++
            while (position < source.length) {
                when (source[position++]) {
                    '\\' -> if (position < source.length) position++
                    '\u0060' -> return
                    '$' -> if (source.getOrNull(position) == '{') {
                        position++
                        skipTemplateExpression(depth + 1)
                    }
                }
            }
        }

        private fun skipTemplateExpression(depth: Int) {
            var braces = 1
            while (position < source.length && braces > 0) {
                when (source[position]) {
                    '\'', '"' -> readString(source[position])
                    '\u0060' -> skipTemplate(depth)
                    '/' -> {
                        if (source.startsWith("//", position)) {
                            position = source.indexOf('\n', position).takeIf { it >= 0 } ?: source.length
                        } else if (source.startsWith("/*", position)) {
                            position = source.indexOf("*/", position + 2).takeIf { it >= 0 }?.plus(2) ?: source.length
                        } else position++
                    }
                    '{' -> { position++; braces++ }
                    '}' -> { position++; braces-- }
                    '\\' -> position = (position + 2).coerceAtMost(source.length)
                    else -> position++
                }
            }
        }

        private fun isIdentifierStart(value: Char): Boolean = value.isLetter() || value == '_' || value == '$'
        private fun isIdentifierPart(value: Char): Boolean = isIdentifierStart(value) || value.isDigit()

        companion object {
            private const val MAX_LITERAL_SIZE = 64 * 1024
            private const val MAX_ARRAY_SIZE = 1024 * 1024
        }
    }
}
