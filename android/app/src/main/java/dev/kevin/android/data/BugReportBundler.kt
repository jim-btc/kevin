package dev.kevin.android.data

import dev.kevin.android.ssh.ExecResult
import dev.kevin.android.ssh.SshSessionManager
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Base64

data class BugReportContext(
    val appVersion: String,
    val androidSdk: Int,
    val deviceModel: String,
    val hostName: String?,
    val connectionSummary: String,
    val usingFastEdge: Boolean,
    val agentCount: Int,
    val activeSurfaceSummary: String?,
    val userNote: String,
    val recentLogs: List<String>,
)

@Serializable
private data class SanitizedBugReportPayload(
    val reportId: String,
    val createdAt: String,
    val platform: String = "android",
    val appVersion: String,
    val androidSdk: Int,
    val deviceModel: String,
    val hostName: String?,
    val connectionSummary: String,
    val usingFastEdge: Boolean,
    val agentCount: Int,
    val activeSurfaceSummary: String?,
    val userNote: String,
    val recentLogs: List<String>,
)

/**
 * Builds sanitized diagnostic bug-report bundles and uploads them to `~/.kevin/bug-reports/<id>/`
 * on the connected Mac over SSH stdin.
 */
object BugReportBundler {
    const val REPORT_ID_PATTERN = "^[A-Za-z0-9_-]{4,64}$"
    const val FILE_REPORT_JSON = "report.json"
    const val FILE_SCREENSHOT_PNG = "screenshot.png"
    const val REDACTED = KevinRemoteLogger.REDACTED

    private val REPORT_ID_REGEX = Regex(REPORT_ID_PATTERN)
    private val ALLOWED_FILE_REGEX = Regex("^(report\\.json|screenshot\\.png|photo-[1-9][0-9]?\\.(?:png|jpg|jpeg|webp|gif))$")

    private val ID_TIMESTAMP_FORMATTER = DateTimeFormatter
        .ofPattern("yyyyMMdd-HHmmss")
        .withZone(ZoneOffset.UTC)

    private val secureRandom = SecureRandom()
    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    // Catches compound secret keys (e.g. ssh_password, auth_token, client_secret, private_key)
    // that KevinRemoteLogger.redactText's word-boundary single-token matcher may leave untouched,
    // while avoiding benign metrics like tokenCount / token_count / total_tokens.
    private val COMPOUND_SECRET_KV_REGEX = Regex(
        pattern = "(\"?\\b[A-Za-z0-9_.-]*(?:password|passwd|passphrase|secret|api[_-]?key|private[_-]?key|authorization|(?:access|refresh|auth|bearer|bot|session|oauth|csrf|jwt|api)[_-]?token)\\b\"?)(\\s*[:=]\\s*)(?!\\[REDACTED\\])(?!Bearer\\s+\\[REDACTED\\])(?!Basic\\s+\\[REDACTED\\])(\"[^\"]*\"|'[^']*'|[^\\s,;\\]}]+)",
        options = setOf(RegexOption.IGNORE_CASE),
    )

    private val KNOWN_TOKEN_PREFIX_REGEX = Regex(
        pattern = "\\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9_]{10,}\\b|\\bgithub_pat_[A-Za-z0-9_]{10,}\\b|\\bxox[baprs]-[A-Za-z0-9-]{10,}\\b|\\bsk-[A-Za-z0-9_-]{16,}\\b",
    )

    private val JWT_REGEX = Regex(
        pattern = "\\beyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\b",
    )

    private val URL_PASSWORD_REGEX = Regex(
        pattern = "([a-zA-Z][a-zA-Z0-9+.-]*://[^/\\s:@]+:)([^@\\s]+)(@)",
    )

    /**
     * Generates a sortable UTC report identifier matching [REPORT_ID_PATTERN],
     * e.g. `android-20261218-143022-a1b2`.
     */
    fun generateReportId(): String = generateReportId(Instant.now(), null)

    internal fun generateReportId(now: Instant, suffixBytes: ByteArray? = null): String {
        val bytes = suffixBytes ?: ByteArray(2).also { secureRandom.nextBytes(it) }
        require(bytes.size >= 2) { "Expected at least 2 random bytes for report ID suffix" }
        val suffix = "%02x%02x".format(bytes[0].toInt() and 0xFF, bytes[1].toInt() and 0xFF)
        val ts = ID_TIMESTAMP_FORMATTER.format(now)
        return "android-$ts-$suffix"
    }

    /**
     * Validates that [reportId] matches `^[A-Za-z0-9_-]{4,64}$`.
     */
    fun validateReportId(reportId: String) {
        require(REPORT_ID_REGEX.matches(reportId)) {
            "Invalid reportId '$reportId': must match $REPORT_ID_PATTERN"
        }
    }

    /**
     * Validates that [fileName] is strictly in the allowlist (`report.json` or `screenshot.png`).
     */
    fun validateFileName(fileName: String) {
        require(ALLOWED_FILE_REGEX.matches(fileName)) {
            "Invalid bug report fileName '$fileName': expected $FILE_REPORT_JSON or $FILE_SCREENSHOT_PNG"
        }
    }

    /**
     * Scrubs private key blocks, passwords, tokens, URL credentials, and secrets from [input].
     */
    fun redactSecrets(input: String): String {
        if (input.isEmpty()) return input
        var out = KevinRemoteLogger.redactText(input)
        out = COMPOUND_SECRET_KV_REGEX.replace(out) { match ->
            val rawKey = match.groupValues[1]
            val sep = match.groupValues[2]
            val rawVal = match.groupValues[3]
            val replacement = if (rawVal.startsWith("\"") && rawVal.endsWith("\"") && rawVal.length >= 2) {
                "\"$REDACTED\""
            } else {
                REDACTED
            }
            "$rawKey$sep$replacement"
        }
        out = URL_PASSWORD_REGEX.replace(out) { match ->
            "${match.groupValues[1]}$REDACTED${match.groupValues[3]}"
        }
        out = KNOWN_TOKEN_PREFIX_REGEX.replace(out, REDACTED)
        out = JWT_REGEX.replace(out, REDACTED)
        return out
    }

    /**
     * Formats a pretty-printed `report.json` payload with all string fields and log lines
     * scrubbed of private keys, passwords, tokens, and secrets.
     */
    fun buildSanitizedReportJson(reportId: String, ctx: BugReportContext): String =
        buildSanitizedReportJson(reportId, ctx, Instant.now())

    internal fun buildSanitizedReportJson(
        reportId: String,
        ctx: BugReportContext,
        createdAt: Instant,
    ): String {
        validateReportId(reportId)
        val payload = SanitizedBugReportPayload(
            reportId = reportId,
            createdAt = DateTimeFormatter.ISO_INSTANT.format(createdAt.truncatedTo(ChronoUnit.SECONDS)),
            appVersion = redactSecrets(ctx.appVersion),
            androidSdk = ctx.androidSdk,
            deviceModel = redactSecrets(ctx.deviceModel),
            hostName = ctx.hostName?.let(::redactSecrets),
            connectionSummary = redactSecrets(ctx.connectionSummary),
            usingFastEdge = ctx.usingFastEdge,
            agentCount = ctx.agentCount,
            activeSurfaceSummary = ctx.activeSurfaceSummary?.let(::redactSecrets),
            userNote = redactSecrets(ctx.userNote),
            recentLogs = ctx.recentLogs.map(::redactSecrets),
        )
        return prettyJson.encodeToString(payload)
    }

    /**
     * Builds a safe POSIX shell command that creates `~/.kevin/bug-reports/$reportId` (`0700`)
     * and writes stdin (optionally through `base64 -d`) to a `0600` file in that directory.
     */
    fun buildWriteFileCommand(
        reportId: String,
        fileName: String,
        base64Decode: Boolean = false,
    ): String {
        validateReportId(reportId)
        validateFileName(fileName)
        val baseDir = "\"\$HOME/.kevin\""
        val reportsRoot = "\"\$HOME/.kevin/bug-reports\""
        val reportDir = "\"\$HOME/.kevin/bug-reports/$reportId\""
        val targetFile = "\"\$HOME/.kevin/bug-reports/$reportId/$fileName\""
        val writeStage = if (base64Decode) {
            "base64 -d > $targetFile"
        } else {
            "cat > $targetFile"
        }
        return "umask 077 && mkdir -p $reportDir && chmod 700 $baseDir $reportsRoot $reportDir && $writeStage && chmod 600 $targetFile"
    }

    /**
     * Uploads `report.json` (plus optional `screenshot.png` and additional attached photos)
     * to `~/.kevin/bug-reports/$reportId/` over the active SSH session and returns
     * `"~/.kevin/bug-reports/$reportId"`.
     */
    suspend fun uploadToHost(
        ssh: SshSessionManager,
        reportId: String,
        reportJson: String,
        screenshotPng: ByteArray?,
        extraPhotos: List<Pair<String, ByteArray>> = emptyList(),
    ): String = uploadWithExec(
        reportId = reportId,
        reportJson = reportJson,
        screenshotPng = screenshotPng,
        extraPhotos = extraPhotos,
    ) { command, stdinBytes ->
        ssh.execOneShot(command, timeoutMs = 30_000L, stdinBytes = stdinBytes)
    }

    internal suspend fun uploadWithExec(
        reportId: String,
        reportJson: String,
        screenshotPng: ByteArray?,
        extraPhotos: List<Pair<String, ByteArray>> = emptyList(),
        execStdin: suspend (command: String, stdinBytes: ByteArray) -> ExecResult,
    ): String {
        validateReportId(reportId)

        val jsonCmd = buildWriteFileCommand(
            reportId = reportId,
            fileName = FILE_REPORT_JSON,
            base64Decode = false,
        )
        val jsonResult = execStdin(jsonCmd, reportJson.toByteArray(Charsets.UTF_8))
        if (jsonResult.exitCode != 0) {
            val detail = jsonResult.stderr.trim().ifBlank { jsonResult.stdout.trim() }
            error("Failed to upload $FILE_REPORT_JSON (exit ${jsonResult.exitCode}): $detail")
        }

        if (screenshotPng != null && screenshotPng.isNotEmpty()) {
            val pngCmd = buildWriteFileCommand(
                reportId = reportId,
                fileName = FILE_SCREENSHOT_PNG,
                base64Decode = true,
            )
            val base64Png = Base64.getEncoder().encode(screenshotPng)
            val pngResult = execStdin(pngCmd, base64Png)
            if (pngResult.exitCode != 0) {
                val detail = pngResult.stderr.trim().ifBlank { pngResult.stdout.trim() }
                error("Failed to upload $FILE_SCREENSHOT_PNG (exit ${pngResult.exitCode}): $detail")
            }
        }

        extraPhotos.take(10).forEachIndexed { idx, (rawName, bytes) ->
            if (bytes.isEmpty()) return@forEachIndexed
            val ext = rawName.substringAfterLast('.', "png")
                .lowercase()
                .filter { it.isLetterOrDigit() }
                .takeIf { it in setOf("png", "jpg", "jpeg", "webp", "gif") }
                ?: "png"
            val fileName = "photo-${idx + 1}.$ext"
            val cmd = buildWriteFileCommand(
                reportId = reportId,
                fileName = fileName,
                base64Decode = true,
            )
            val b64 = Base64.getEncoder().encode(bytes)
            val res = execStdin(cmd, b64)
            if (res.exitCode != 0) {
                val detail = res.stderr.trim().ifBlank { res.stdout.trim() }
                error("Failed to upload $fileName (exit ${res.exitCode}): $detail")
            }
        }

        return "~/.kevin/bug-reports/$reportId"
    }
}
