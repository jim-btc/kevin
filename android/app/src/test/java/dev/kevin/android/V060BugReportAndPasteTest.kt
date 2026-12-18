package dev.kevin.android

import dev.kevin.android.data.BugReportBundler
import dev.kevin.android.data.BugReportContext
import dev.kevin.android.data.KevinRemoteLogger
import dev.kevin.android.ssh.ExecResult
import dev.kevin.android.ui.resolveImageExtension
import dev.kevin.android.ui.sanitizeClipboardFileName
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.Base64

class V060BugReportAndPasteTest {

    private val reportIdRegex = Regex("^[A-Za-z0-9_-]{4,64}$")

    @Test
    fun generateReportIdMatchesFormatAndIsSortableByTimestamp() {
        val id1 = BugReportBundler.generateReportId()
        assertTrue("Generated ID '$id1' must match allowlist", reportIdRegex.matches(id1))
        assertTrue("Generated ID '$id1' should have android- prefix", id1.startsWith("android-"))

        val earlier = BugReportBundler.generateReportId(
            now = Instant.parse("2026-12-18T14:30:22Z"),
            suffixBytes = byteArrayOf(0xA1.toByte(), 0xB2.toByte()),
        )
        val later = BugReportBundler.generateReportId(
            now = Instant.parse("2026-12-18T14:30:23Z"),
            suffixBytes = byteArrayOf(0x00, 0x01),
        )
        assertEquals("android-20261218-143022-a1b2", earlier)
        assertEquals("android-20261218-143023-0001", later)
        assertTrue("Report IDs must sort chronologically", earlier < later)
    }

    @Test
    fun reportIdRejectsInjectionsTraversalAndInvalidLengths() {
        val validIds = listOf(
            "abcd",
            "android-20261218-143022-a1b2",
            "report_01-XYZ",
            "a".repeat(64),
        )
        validIds.forEach { id ->
            BugReportBundler.validateReportId(id)
        }

        val invalidIds = listOf(
            "",
            "abc",
            "a".repeat(65),
            "../etc",
            "foo/bar",
            "foo\\bar",
            "id;rm -rf /",
            "id$(whoami)",
            "id`uname`",
            "id && echo hi",
            "id'quote",
            "id\"quote",
            "id with space",
            "id\nnewline",
            "id.dot",
        )
        invalidIds.forEach { bad ->
            assertThrows("Expected rejection for reportId '$bad'", IllegalArgumentException::class.java) {
                BugReportBundler.validateReportId(bad)
            }
            assertThrows("Expected buildWriteFileCommand rejection for '$bad'", IllegalArgumentException::class.java) {
                BugReportBundler.buildWriteFileCommand(bad, BugReportBundler.FILE_REPORT_JSON)
            }
            assertThrows("Expected buildSanitizedReportJson rejection for '$bad'", IllegalArgumentException::class.java) {
                BugReportBundler.buildSanitizedReportJson(
                    reportId = bad,
                    ctx = sampleContext(),
                )
            }
        }
    }

    @Test
    fun fileNameAllowlistAllowsOnlyReportJsonAndScreenshotPng() {
        val jsonCmd = BugReportBundler.buildWriteFileCommand("android-20261218-143022-a1b2", "report.json")
        assertTrue(jsonCmd.contains("report.json"))
        val pngCmd = BugReportBundler.buildWriteFileCommand(
            "android-20261218-143022-a1b2",
            "screenshot.png",
            base64Decode = true,
        )
        assertTrue(pngCmd.contains("screenshot.png"))

        val rejectedNames = listOf(
            "",
            "other.txt",
            "report.jsonl",
            "SCREENSHOT.PNG",
            "../report.json",
            "sub/report.json",
            "report.json;id",
            "report.json && cat /etc/passwd",
            ".ssh/authorized_keys",
            "report.json\n",
        )
        rejectedNames.forEach { badName ->
            assertThrows("Expected rejection for fileName '$badName'", IllegalArgumentException::class.java) {
                BugReportBundler.validateFileName(badName)
            }
            assertThrows("Expected command rejection for fileName '$badName'", IllegalArgumentException::class.java) {
                BugReportBundler.buildWriteFileCommand("android-20261218-143022-a1b2", badName)
            }
        }
    }

    @Test
    fun buildSanitizedReportJsonPrettyPrintsAndRedactsSecrets() {
        val openSshKey = """
            -----BEGIN OPENSSH PRIVATE KEY-----
            b3BlbnNzaC1rZXktdjEAAAAABG5vbmUAAAAEbm9uZQAAAAAAAAABAAAAMwAAAAtzc2gtZW
            SUPER_SECRET_OPENSSH_BODY_999999
            -----END OPENSSH PRIVATE KEY-----
        """.trimIndent()
        val unclosedRsaKey = "-----BEGIN RSA PRIVATE KEY-----\nMIIEowIBAAKCAQEA_UNCLOSED_KEY_MATERIAL"

        val ctx = BugReportContext(
            appVersion = "0.6.0",
            androidSdk = 35,
            deviceModel = "Pixel 9 Pro",
            hostName = "dev-mac token=host_secret_123",
            connectionSummary = "SSH https://dev:urlPass99@host.local:2222 Bearer my.bearer.secret",
            usingFastEdge = true,
            agentCount = 3,
            activeSurfaceSummary = "surface-1 ssh_password=\"quoted pass!\" Basic dXNlcjpwYXNz",
            userNote = "Crash after paste.\n$openSshKey\npassword=my-secret-pass api_key=ak_live_987654",
            recentLogs = listOf(
                """{"ts":"2026-12-18T14:30:00Z","level":"ERROR","cat":"ssh","msg":"key leak $unclosedRsaKey"}""",
                """{"ts":"2026-12-18T14:30:01Z","level":"INFO","cat":"chat","msg":"client_secret=sec_abc ghp_superSecretGitHubToken12345 sk-antigravitySecretToken123456 tokenCount=42"}""",
            ),
        )

        val reportId = "android-20261218-143022-a1b2"
        val jsonText = BugReportBundler.buildSanitizedReportJson(
            reportId = reportId,
            ctx = ctx,
            createdAt = Instant.parse("2026-12-18T14:30:22Z"),
        )

        // Pretty-printed JSON contains newlines and indentation
        assertTrue("Expected pretty-printed JSON", jsonText.contains("\n    \"reportId\":"))

        val forbiddenSecrets = listOf(
            "BEGIN OPENSSH PRIVATE KEY",
            "SUPER_SECRET_OPENSSH_BODY_999999",
            "BEGIN RSA PRIVATE KEY",
            "UNCLOSED_KEY_MATERIAL",
            "host_secret_123",
            "urlPass99",
            "my.bearer.secret",
            "quoted pass!",
            "dXNlcjpwYXNz",
            "my-secret-pass",
            "ak_live_987654",
            "sec_abc",
            "ghp_superSecretGitHubToken12345",
            "sk-antigravitySecretToken123456",
        )
        forbiddenSecrets.forEach { secret ->
            assertFalse("Secret '$secret' leaked into report.json", jsonText.contains(secret))
        }

        val parsed = Json.parseToJsonElement(jsonText).jsonObject
        assertEquals(reportId, parsed["reportId"]!!.jsonPrimitive.content)
        assertEquals("2026-12-18T14:30:22Z", parsed["createdAt"]!!.jsonPrimitive.content)
        assertEquals("android", parsed["platform"]!!.jsonPrimitive.content)
        assertEquals("0.6.0", parsed["appVersion"]!!.jsonPrimitive.content)
        assertEquals(35, parsed["androidSdk"]!!.jsonPrimitive.int)
        assertEquals("Pixel 9 Pro", parsed["deviceModel"]!!.jsonPrimitive.content)
        assertEquals(true, parsed["usingFastEdge"]!!.jsonPrimitive.boolean)
        assertEquals(3, parsed["agentCount"]!!.jsonPrimitive.int)
        assertTrue(parsed["userNote"]!!.jsonPrimitive.content.contains(KevinRemoteLogger.REDACTED_PRIVATE_KEY))
        assertTrue(parsed["userNote"]!!.jsonPrimitive.content.contains("password=${BugReportBundler.REDACTED}"))
        assertTrue(parsed["connectionSummary"]!!.jsonPrimitive.content.contains("Bearer ${BugReportBundler.REDACTED}"))
        assertTrue(parsed["connectionSummary"]!!.jsonPrimitive.content.contains("https://dev:${BugReportBundler.REDACTED}@host.local:2222"))

        val logs = parsed["recentLogs"]!!.jsonArray
        assertEquals(2, logs.size)
        assertTrue(logs[0].jsonPrimitive.content.contains(KevinRemoteLogger.REDACTED_PRIVATE_KEY))
        assertTrue(logs[1].jsonPrimitive.content.contains("tokenCount=42"))
        assertTrue(logs[1].jsonPrimitive.content.contains("client_secret=${BugReportBundler.REDACTED}"))
    }

    @Test
    fun buildWriteFileCommandConstructsSecurePosixCommandsForJsonAndBase64Png() {
        val reportId = "android-20261218-143022-c3d4"

        val jsonCmd = BugReportBundler.buildWriteFileCommand(
            reportId = reportId,
            fileName = "report.json",
            base64Decode = false,
        )
        assertEquals(
            "umask 077 && mkdir -p \"\$HOME/.kevin/bug-reports/$reportId\" && chmod 700 \"\$HOME/.kevin\" \"\$HOME/.kevin/bug-reports\" \"\$HOME/.kevin/bug-reports/$reportId\" && cat > \"\$HOME/.kevin/bug-reports/$reportId/report.json\" && chmod 600 \"\$HOME/.kevin/bug-reports/$reportId/report.json\"",
            jsonCmd,
        )

        val pngCmd = BugReportBundler.buildWriteFileCommand(
            reportId = reportId,
            fileName = "screenshot.png",
            base64Decode = true,
        )
        assertEquals(
            "umask 077 && mkdir -p \"\$HOME/.kevin/bug-reports/$reportId\" && chmod 700 \"\$HOME/.kevin\" \"\$HOME/.kevin/bug-reports\" \"\$HOME/.kevin/bug-reports/$reportId\" && base64 -d > \"\$HOME/.kevin/bug-reports/$reportId/screenshot.png\" && chmod 600 \"\$HOME/.kevin/bug-reports/$reportId/screenshot.png\"",
            pngCmd,
        )
    }

    @Test
    fun uploadWithExecStreamsJsonAndBase64ScreenshotAndChecksExitStatus() = runTest {
        val reportId = "android-20261218-143022-e5f6"
        val reportJson = "{\"ok\":true}"
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x01, 0x02)

        val recorded = mutableListOf<Pair<String, ByteArray>>()
        val remotePath = BugReportBundler.uploadWithExec(
            reportId = reportId,
            reportJson = reportJson,
            screenshotPng = pngBytes,
        ) { command, stdinBytes ->
            recorded += command to stdinBytes
            ExecResult(exitCode = 0, stdout = "", stderr = "")
        }

        assertEquals("~/.kevin/bug-reports/$reportId", remotePath)
        assertEquals(2, recorded.size)
        assertEquals(
            BugReportBundler.buildWriteFileCommand(reportId, "report.json", base64Decode = false),
            recorded[0].first,
        )
        assertEquals(reportJson, recorded[0].second.toString(Charsets.UTF_8))

        assertEquals(
            BugReportBundler.buildWriteFileCommand(reportId, "screenshot.png", base64Decode = true),
            recorded[1].first,
        )
        val decodedPng = Base64.getDecoder().decode(recorded[1].second)
        assertArrayEquals(pngBytes, decodedPng)

        // Skips screenshot upload when null or empty
        val recordedJsonOnly = mutableListOf<String>()
        val pathNoShot = BugReportBundler.uploadWithExec(
            reportId = reportId,
            reportJson = reportJson,
            screenshotPng = byteArrayOf(),
        ) { command, _ ->
            recordedJsonOnly += command
            ExecResult(exitCode = 0, stdout = "", stderr = "")
        }
        assertEquals("~/.kevin/bug-reports/$reportId", pathNoShot)
        assertEquals(1, recordedJsonOnly.size)

        // Fails cleanly on non-zero SSH exit code
        var threw = false
        try {
            BugReportBundler.uploadWithExec(
                reportId = reportId,
                reportJson = reportJson,
                screenshotPng = null,
            ) { _, _ ->
                ExecResult(exitCode = 1, stdout = "", stderr = "Permission denied")
            }
        } catch (err: IllegalStateException) {
            threw = true
            assertTrue(err.message!!.contains("Permission denied"))
        }
        assertTrue("Expected IllegalStateException on non-zero exit code", threw)
    }

    @Test
    fun clipboardImageFileNameSanitizationAndMimeResolution() {
        assertEquals("png", resolveImageExtension("image/png"))
        assertEquals("jpg", resolveImageExtension("image/jpeg"))
        assertEquals("webp", resolveImageExtension("image/webp"))
        assertEquals("gif", resolveImageExtension("image/gif"))
        assertEquals("png", resolveImageExtension(null))

        assertEquals("clip_shot.png", sanitizeClipboardFileName("/tmp/path/clip shot.png", "image/png"))
        assertEquals("photo.jpg", sanitizeClipboardFileName("photo", "image/jpeg"))
        val generated = sanitizeClipboardFileName(null, "image/webp")
        assertTrue(generated.startsWith("pasted-image-"))
        assertTrue(generated.endsWith(".webp"))
    }

    private fun sampleContext(): BugReportContext = BugReportContext(
        appVersion = "0.6.0",
        androidSdk = 35,
        deviceModel = "Pixel 9",
        hostName = "dev-mac",
        connectionSummary = "SSH connected",
        usingFastEdge = false,
        agentCount = 1,
        activeSurfaceSummary = "surface-1",
        userNote = "Test note",
        recentLogs = emptyList(),
    )
}
