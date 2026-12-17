package dev.kevin.android

import dev.kevin.android.data.KevinRemoteLogger
import dev.kevin.android.data.RemoteLogRecord
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class KevinRemoteLoggerTest {

    private val json = Json { ignoreUnknownKeys = false }

    @Test
    fun ndjsonFormattingProducesValidSingleLineRecords() {
        val fixedNow = Instant.parse("2026-12-17T13:55:00.789Z")
        val logger = KevinRemoteLogger(clock = { fixedNow })

        logger.log(
            level = "warn",
            category = "SSH",
            message = "Reconnect attempt\nline2 \"quoted\"",
            fields = mapOf("host" to "mac-studio", "attempt" to "2"),
        )

        val lines = logger.recentLines()
        assertEquals(1, lines.size)
        val line = lines.single()
        assertFalse("NDJSON line must not contain raw newlines", line.contains('\n'))
        assertFalse("NDJSON line must not contain raw CR", line.contains('\r'))

        val decoded = json.decodeFromString<RemoteLogRecord>(line)
        assertEquals("2026-12-17T13:55:00Z", decoded.ts)
        assertEquals("WARN", decoded.level)
        assertEquals("ssh", decoded.cat)
        assertEquals("Reconnect attempt\nline2 \"quoted\"", decoded.msg)
        assertEquals(mapOf("host" to "mac-studio", "attempt" to "2"), decoded.fields)
        assertTrue(line.contains("\"ts\":\"2026-12-17T13:55:00Z\""))
        assertTrue(line.contains("\"level\":\"WARN\""))
        assertTrue(line.contains("\"cat\":\"ssh\""))
        assertTrue(line.contains("\"msg\":"))
        assertTrue(line.contains("\"fields\":"))
    }

    @Test
    fun secretRedactionScrubsPrivateKeysSensitiveFieldsAndBearerTokens() {
        val logger = KevinRemoteLogger(clock = { Instant.parse("2026-12-17T13:55:00Z") })

        val openSshKey = """
            -----BEGIN OPENSSH PRIVATE KEY-----
            b3BlbnNzaC1rZXktdjEAAAAABG5vbmUAAAAEbm9uZQAAAAAAAAABAAAAMwAAAAtzc2gtZW
            QyNTUxOQAAACBsuperSecretKeyMaterialShouldNeverLeakToRemoteLogs123456
            -----END OPENSSH PRIVATE KEY-----
        """.trimIndent()

        val rsaUnclosedKey = "-----BEGIN RSA PRIVATE KEY-----\nMIIEowIBAAKCAQEAsecretUnclosedBody"

        logger.log(
            level = "ERROR",
            category = "ssh",
            message = "Auth failed with $openSshKey and Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.superSecret.sig and password=my-pass",
            fields = mapOf(
                "password" to "hunter2",
                "sshPassword" to "s3cr3t",
                "passphrase" to "unlock-phrase",
                "token" to "tok_live_12345",
                "auth_token" to "tok_auth_999",
                "clientSecret" to "sec_xyz",
                "authorization" to "Bearer another.jwt.token",
                "rawPayload" to "header=Bearer inlineSecretBearer123 key=$rsaUnclosedKey",
                "host" to "dev-mac",
                "tokenCount" to "42",
            ),
        )

        val line = logger.recentLines().single()
        assertFalse(line.contains("superSecretKeyMaterial"))
        assertFalse(line.contains("BEGIN OPENSSH PRIVATE KEY"))
        assertFalse(line.contains("secretUnclosedBody"))
        assertFalse(line.contains("BEGIN RSA PRIVATE KEY"))
        assertFalse(line.contains("eyJhbGciOiJIUzI1NiJ9"))
        assertFalse(line.contains("my-pass"))
        assertFalse(line.contains("hunter2"))
        assertFalse(line.contains("s3cr3t"))
        assertFalse(line.contains("unlock-phrase"))
        assertFalse(line.contains("tok_live_12345"))
        assertFalse(line.contains("tok_auth_999"))
        assertFalse(line.contains("sec_xyz"))
        assertFalse(line.contains("another.jwt.token"))
        assertFalse(line.contains("inlineSecretBearer123"))

        val record = json.decodeFromString<RemoteLogRecord>(line)
        assertTrue(record.msg.contains(KevinRemoteLogger.REDACTED_PRIVATE_KEY))
        assertTrue(record.msg.contains("Bearer ${KevinRemoteLogger.REDACTED}"))
        assertTrue(record.msg.contains("password=${KevinRemoteLogger.REDACTED}"))
        assertEquals(KevinRemoteLogger.REDACTED, record.fields["password"])
        assertEquals(KevinRemoteLogger.REDACTED, record.fields["sshPassword"])
        assertEquals(KevinRemoteLogger.REDACTED, record.fields["passphrase"])
        assertEquals(KevinRemoteLogger.REDACTED, record.fields["token"])
        assertEquals(KevinRemoteLogger.REDACTED, record.fields["auth_token"])
        assertEquals(KevinRemoteLogger.REDACTED, record.fields["clientSecret"])
        assertEquals(KevinRemoteLogger.REDACTED, record.fields["authorization"])
        assertTrue(record.fields["rawPayload"]!!.contains("Bearer ${KevinRemoteLogger.REDACTED}"))
        assertTrue(record.fields["rawPayload"]!!.contains(KevinRemoteLogger.REDACTED_PRIVATE_KEY))
        assertEquals("dev-mac", record.fields["host"])
        assertEquals("42", record.fields["tokenCount"])
    }

    @Test
    fun ringBufferEnforcesMax500CapAndPreservesNewestEvents() {
        val logger = KevinRemoteLogger(clock = { Instant.parse("2026-12-17T13:55:00Z") })

        for (i in 1..650) {
            logger.log("INFO", "chat", "event-$i")
        }

        assertEquals(KevinRemoteLogger.MAX_BUFFERED_EVENTS, logger.bufferedCount())
        val all = logger.recentLines(limit = 1_000)
        assertEquals(500, all.size)

        val first = json.decodeFromString<RemoteLogRecord>(all.first())
        val last = json.decodeFromString<RemoteLogRecord>(all.last())
        assertEquals("event-151", first.msg)
        assertEquals("event-650", last.msg)

        val tail10 = logger.recentLines(limit = 10)
        assertEquals(10, tail10.size)
        assertEquals("event-641", json.decodeFromString<RemoteLogRecord>(tail10.first()).msg)
        assertEquals("event-650", json.decodeFromString<RemoteLogRecord>(tail10.last()).msg)
        assertTrue(logger.recentLines(0).isEmpty())
    }

    @Test
    fun buildRemoteAppendCommandValidatesUtcDateAndBuildsSafeShellCommand() {
        val logger = KevinRemoteLogger()
        val cmd = logger.buildRemoteAppendCommand("2026-12-17")

        assertTrue(cmd.contains("mkdir -p \"\$HOME/.kevin/logs\""))
        assertTrue(cmd.contains("chmod 700 \"\$HOME/.kevin/logs\""))
        assertTrue(cmd.contains("cat >> \"\$HOME/.kevin/logs/android-2026-12-17.jsonl\""))
        assertTrue(cmd.contains("umask 077"))

        val invalidDates = listOf(
            "",
            "2026-1-1",
            "2026/12/17",
            "20261217",
            "2026-12-17; rm -rf ~",
            "../2026-12-17",
            "2026-12-17\nid",
            "2026-12-17 ",
        )
        for (bad in invalidDates) {
            assertThrows("Expected rejection for '$bad'", IllegalArgumentException::class.java) {
                logger.buildRemoteAppendCommand(bad)
            }
        }
    }

    @Test
    fun flushSuccessDrainsBufferInBatchesOf100() = runTest {
        val logger = KevinRemoteLogger(clock = { Instant.parse("2026-12-17T13:55:00Z") })

        for (i in 1..230) {
            logger.log("INFO", "kevind", "msg-$i")
        }
        assertEquals(230, logger.bufferedCount())

        val sentPayloads = mutableListOf<Pair<String, String>>()

        val firstSent = logger.flushToHost { command, stdinBytes ->
            sentPayloads.add(command to stdinBytes.toString(Charsets.UTF_8))
            true
        }
        assertEquals(100, firstSent)
        assertEquals(130, logger.bufferedCount())

        val secondSent = logger.flushToHost { command, stdinBytes ->
            sentPayloads.add(command to stdinBytes.toString(Charsets.UTF_8))
            true
        }
        assertEquals(100, secondSent)
        assertEquals(30, logger.bufferedCount())

        val thirdSent = logger.flushToHost { command, stdinBytes ->
            sentPayloads.add(command to stdinBytes.toString(Charsets.UTF_8))
            true
        }
        assertEquals(30, thirdSent)
        assertEquals(0, logger.bufferedCount())
        assertTrue(logger.recentLines().isEmpty())

        val fourthSent = logger.flushToHost { _, _ ->
            error("Should not invoke execStdin when buffer is empty")
        }
        assertEquals(0, fourthSent)

        assertEquals(3, sentPayloads.size)
        val expectedCmd = logger.buildRemoteAppendCommand("2026-12-17")
        sentPayloads.forEach { (cmd, _) -> assertEquals(expectedCmd, cmd) }

        val batch1Lines = sentPayloads[0].second.trimEnd('\n').split('\n')
        val batch3Lines = sentPayloads[2].second.trimEnd('\n').split('\n')
        assertEquals(100, batch1Lines.size)
        assertEquals(30, batch3Lines.size)
        assertEquals("msg-1", json.decodeFromString<RemoteLogRecord>(batch1Lines.first()).msg)
        assertEquals("msg-100", json.decodeFromString<RemoteLogRecord>(batch1Lines.last()).msg)
        assertEquals("msg-201", json.decodeFromString<RemoteLogRecord>(batch3Lines.first()).msg)
        assertEquals("msg-230", json.decodeFromString<RemoteLogRecord>(batch3Lines.last()).msg)
    }

    @Test
    fun flushFailureRequeuesAtHeadInOrderWithoutDataLoss() = runTest {
        val logger = KevinRemoteLogger(clock = { Instant.parse("2026-12-17T13:55:00Z") })

        logger.log("INFO", "cmux", "first")
        logger.log("WARN", "cmux", "second")
        logger.log("ERROR", "cmux", "third")

        val flushStarted = CompletableDeferred<Unit>()
        val allowFailure = CompletableDeferred<Unit>()

        val flushJob = launch {
            val sent = logger.flushToHost { _, _ ->
                flushStarted.complete(Unit)
                allowFailure.await()
                false
            }
            assertEquals(0, sent)
        }

        flushStarted.await()
        // Concurrent log arrives while flush is in-flight
        logger.log("INFO", "cmux", "fourth-during-flush")
        allowFailure.complete(Unit)
        flushJob.join()

        // Original 3 must be restored ahead of fourth-during-flush
        val lines = logger.recentLines(10)
        assertEquals(4, lines.size)
        val messages = lines.map { json.decodeFromString<RemoteLogRecord>(it).msg }
        assertEquals(listOf("first", "second", "third", "fourth-during-flush"), messages)

        // Subsequent successful flush delivers all 4 in exact order
        var delivered = ""
        val sentNow = logger.flushToHost { _, stdinBytes ->
            delivered = stdinBytes.toString(Charsets.UTF_8)
            true
        }
        assertEquals(4, sentNow)
        assertEquals(0, logger.bufferedCount())
        val deliveredMessages = delivered.trimEnd('\n').split('\n')
            .map { json.decodeFromString<RemoteLogRecord>(it).msg }
        assertEquals(listOf("first", "second", "third", "fourth-during-flush"), deliveredMessages)
    }

    @Test
    fun flushExceptionDoesNotCrashAndRequeuesRespectingRingCap() = runTest {
        val logger = KevinRemoteLogger(clock = { Instant.parse("2026-12-17T13:55:00Z") })

        for (i in 1..100) {
            logger.log("INFO", "fast-edge", "initial-$i")
        }

        val flushStarted = CompletableDeferred<Unit>()
        val triggerThrow = CompletableDeferred<Unit>()

        val job = launch {
            val sent = logger.flushToHost { _, _ ->
                flushStarted.complete(Unit)
                triggerThrow.await()
                throw IllegalStateException("SSH channel disconnected")
            }
            assertEquals(0, sent)
        }

        flushStarted.await()
        // Fill 450 newer items while flush of 100 is in-flight (total 550 -> cap 500)
        for (i in 1..450) {
            logger.log("INFO", "fast-edge", "newer-$i")
        }
        triggerThrow.complete(Unit)
        job.join()

        assertEquals(KevinRemoteLogger.MAX_BUFFERED_EVENTS, logger.bufferedCount())
        val messages = logger.recentLines(500).map { json.decodeFromString<RemoteLogRecord>(it).msg }
        assertEquals("initial-51", messages.first())
        assertEquals("newer-450", messages.last())
    }

    @Test
    fun disabledLoggerKeepsTinyTailAndNeverSendsSshTraffic() = runTest {
        val logger = KevinRemoteLogger(clock = { Instant.parse("2026-12-17T13:55:00Z") })

        for (i in 1..50) {
            logger.log("INFO", "prompt", "before-$i")
        }
        assertEquals(50, logger.bufferedCount())

        logger.setEnabled(false)
        assertFalse(logger.isEnabled())
        assertEquals(KevinRemoteLogger.DISABLED_TAIL_CAP, logger.bufferedCount())

        for (i in 1..30) {
            logger.log("INFO", "prompt", "while-disabled-$i")
        }
        assertEquals(KevinRemoteLogger.DISABLED_TAIL_CAP, logger.bufferedCount())

        var sshInvoked = false
        val flushed = logger.flushToHost { _, _ ->
            sshInvoked = true
            true
        }
        assertEquals(0, flushed)
        assertFalse(sshInvoked)

        logger.setEnabled(true)
        assertTrue(logger.isEnabled())
        val flushedAfterEnable = logger.flushToHost { _, _ -> true }
        assertEquals(KevinRemoteLogger.DISABLED_TAIL_CAP, flushedAfterEnable)
        assertEquals(0, logger.bufferedCount())
    }

    @Test
    fun midnightUtcRolloverFlushesEachDateToItsOwnFileAndHandlesPartialFailure() = runTest {
        var currentNow = Instant.parse("2026-12-17T23:59:59Z")
        val logger = KevinRemoteLogger(clock = { currentNow })

        logger.log("INFO", "ssh", "day1-a")
        logger.log("INFO", "ssh", "day1-b")
        currentNow = Instant.parse("2026-12-18T00:00:01Z")
        logger.log("INFO", "ssh", "day2-a")

        val commands = mutableListOf<String>()
        val sent = logger.flushToHost { cmd, _ ->
            commands.add(cmd)
            // Succeed day 1, fail day 2
            cmd.contains("android-2026-12-17.jsonl")
        }

        assertEquals(2, sent)
        assertEquals(2, commands.size)
        assertTrue(commands[0].contains("android-2026-12-17.jsonl"))
        assertTrue(commands[1].contains("android-2026-12-18.jsonl"))

        assertEquals(1, logger.bufferedCount())
        val remaining = json.decodeFromString<RemoteLogRecord>(logger.recentLines().single())
        assertEquals("day2-a", remaining.msg)
    }

    @Test
    fun concurrentLoggingFromMultipleThreadsIsSafe() {
        val logger = KevinRemoteLogger(clock = { Instant.parse("2026-12-17T13:55:00Z") })
        val threads = 8
        val perThread = 200
        val pool = Executors.newFixedThreadPool(threads)
        val latch = CountDownLatch(threads)
        val errors = AtomicInteger(0)

        for (t in 0 until threads) {
            pool.submit {
                try {
                    for (i in 0 until perThread) {
                        logger.log("INFO", "ssh", "t$t-$i", mapOf("thread" to t.toString()))
                    }
                } catch (_: Throwable) {
                    errors.incrementAndGet()
                } finally {
                    latch.countDown()
                }
            }
        }

        assertTrue(latch.await(10, TimeUnit.SECONDS))
        pool.shutdownNow()
        assertEquals(0, errors.get())
        assertEquals(KevinRemoteLogger.MAX_BUFFERED_EVENTS, logger.bufferedCount())
    }
}
