package dev.kevin.android.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import dev.kevin.android.ui.theme.KevinColors

/**
 * Lightweight, zero-dependency multi-language syntax highlighter for GitHub Dark palette.
 * Used across Chat fenced code blocks, Unified Git Diffs, and the Host File Viewer.
 */
object SyntaxHighlighter {
    private val COLOR_KEYWORD = Color(0xFFFF7B72)
    private val COLOR_STRING = Color(0xFFA5D6FF)
    private val COLOR_COMMENT = Color(0xFF8B949E)
    private val COLOR_NUMBER = Color(0xFF79C0FF)
    private val COLOR_TYPE = Color(0xFFFFA657)
    private val COLOR_ANNOTATION = Color(0xFFD2A8FF)
    private val COLOR_JSON_KEY = Color(0xFF7EE787)

    private val COMMON_KEYWORDS = setOf(
        "fun", "val", "var", "class", "object", "interface", "enum", "sealed", "data",
        "override", "private", "public", "protected", "internal", "suspend", "inline",
        "import", "package", "return", "if", "else", "when", "for", "while", "do", "break",
        "continue", "try", "catch", "finally", "throw", "null", "true", "false", "this", "super",
        "func", "let", "struct", "actor", "protocol", "extension", "guard", "async", "await",
        "throws", "defer", "case", "switch", "default", "static", "final", "mutating", "init",
        "const", "function", "export", "from", "type", "extends", "implements", "new", "typeof",
        "def", "lambda", "yield", "with", "as", "pass", "raise", "except", "elif", "None", "True", "False",
        "fn", "pub", "mod", "use", "impl", "trait", "match", "mut", "ref", "where", "crate",
        "go", "chan", "select", "range", "map", "nil", "then", "fi", "esac", "done", "local", "echo",
    )

    private val TOKEN_REGEX = Regex(
        """(//[^\n]*|#[^\n]*|/\*[\s\S]*?\*/)|""" + // 1: comment
            """("(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|`(?:\\.|[^`\\])*`)|""" + // 2: string
            """(@[A-Za-z_][A-Za-z0-9_]*)|""" + // 3: annotation
            """(\b0x[0-9a-fA-F_]+\b|\b\d+(?:\.\d+)?[fFdDlLuU]?\b)|""" + // 4: number
            """(\b[A-Z][A-Za-z0-9_]*\b)|""" + // 5: type/class identifier
            """(\b[a-z_][A-Za-z0-9_]*\b)""" // 6: identifier / keyword
    )

    private val JSON_LINE_REGEX = Regex(
        """("(?:\\.|[^"\\])*")\s*:|("(?:\\.|[^"\\])*")|(\b(?:true|false|null)\b)|(-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?)"""
    )

    fun detectLanguageFromPath(path: String): String {
        val ext = path.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "kt", "kts" -> "kotlin"
            "swift" -> "swift"
            "ts", "tsx" -> "ts"
            "js", "jsx", "mjs", "cjs" -> "js"
            "py" -> "python"
            "rs" -> "rust"
            "go" -> "go"
            "sh", "bash", "zsh" -> "bash"
            "json", "jsonl" -> "json"
            "yml", "yaml" -> "yaml"
            "xml", "plist", "html" -> "xml"
            "md" -> "markdown"
            else -> ext
        }
    }

    fun highlight(code: String, language: String = ""): AnnotatedString {
        if (code.isEmpty()) return AnnotatedString("")
        val lang = language.trim().lowercase()
        if (lang == "json" || lang == "jsonl") {
            return highlightJson(code)
        }
        val allowHashComment = lang in setOf("python", "py", "bash", "sh", "zsh", "shell", "yaml", "yml", "toml", "ruby", "rb", "")
        return buildAnnotatedString {
            append(code)
            for (match in TOKEN_REGEX.findAll(code)) {
                val start = match.range.first
                val end = match.range.last + 1
                val comment = match.groups[1]?.value
                val str = match.groups[2]?.value
                val ann = match.groups[3]?.value
                val num = match.groups[4]?.value
                val typeId = match.groups[5]?.value
                val word = match.groups[6]?.value

                when {
                    comment != null -> {
                        if (comment.startsWith("#") && !allowHashComment) continue
                        addStyle(SpanStyle(color = COLOR_COMMENT, fontStyle = FontStyle.Italic), start, end)
                    }
                    str != null -> {
                        addStyle(SpanStyle(color = COLOR_STRING), start, end)
                    }
                    ann != null -> {
                        addStyle(SpanStyle(color = COLOR_ANNOTATION), start, end)
                    }
                    num != null -> {
                        addStyle(SpanStyle(color = COLOR_NUMBER), start, end)
                    }
                    typeId != null -> {
                        val color = if (typeId in COMMON_KEYWORDS) COLOR_KEYWORD else COLOR_TYPE
                        addStyle(SpanStyle(color = color), start, end)
                    }
                    word != null && word in COMMON_KEYWORDS -> {
                        addStyle(SpanStyle(color = COLOR_KEYWORD, fontWeight = FontWeight.Medium), start, end)
                    }
                }
            }
        }
    }

    private fun highlightJson(code: String): AnnotatedString = buildAnnotatedString {
        append(code)
        for (match in JSON_LINE_REGEX.findAll(code)) {
            val key = match.groups[1]
            val str = match.groups[2]
            val kw = match.groups[3]
            val num = match.groups[4]
            when {
                key != null -> addStyle(SpanStyle(color = COLOR_JSON_KEY), key.range.first, key.range.last + 1)
                str != null -> addStyle(SpanStyle(color = COLOR_STRING), str.range.first, str.range.last + 1)
                kw != null -> addStyle(SpanStyle(color = COLOR_KEYWORD), kw.range.first, kw.range.last + 1)
                num != null -> addStyle(SpanStyle(color = COLOR_NUMBER), num.range.first, num.range.last + 1)
            }
        }
    }

    fun highlightDiffLine(line: String, language: String = ""): AnnotatedString {
        if (line.isEmpty()) return AnnotatedString(" ")
        val prefix = line[0]
        if (line.startsWith("@@") || line.startsWith("diff --git") || line.startsWith("+++") || line.startsWith("---")) {
            return buildAnnotatedString {
                append(line)
                addStyle(
                    SpanStyle(
                        color = if (line.startsWith("@@")) COLOR_ANNOTATION else KevinColors.TextSecondary,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    0,
                    line.length,
                )
            }
        }
        val body = if (prefix == '+' || prefix == '-' || prefix == ' ') line.substring(1) else line
        val highlightedBody = highlight(body, language)
        return buildAnnotatedString {
            if (prefix == '+' || prefix == '-' || prefix == ' ') {
                append(prefix)
                val prefixColor = when (prefix) {
                    '+' -> KevinColors.DiffAdd
                    '-' -> KevinColors.DiffRemove
                    else -> KevinColors.TextMuted
                }
                addStyle(SpanStyle(color = prefixColor, fontWeight = FontWeight.Bold), 0, 1)
            }
            append(highlightedBody)
        }
    }
}
