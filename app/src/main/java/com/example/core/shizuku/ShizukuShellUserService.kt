package com.example.core.shizuku

import android.app.Application
import android.os.Process
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.system.exitProcess

@Serializable
data class UserServiceExecPayload(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean,
    val error: String? = null
)

class ShizukuShellUserService : IShizukuShellService.Stub {

    @Suppress("unused")
    constructor(application: Application)

    constructor()

    private val json = Json { encodeDefaults = true }

    override fun getUid(): Int = Process.myUid()

    override fun getSeContext(): String {
        return try {
            File("/proc/self/attr/current").readText().trim('\u0000', '\n', ' ')
        } catch (_: Throwable) {
            "unavailable"
        }
    }

    override fun execCommand(argv: Array<String>?, timeoutMs: Long): String {
        if (argv == null || !CommandAllowlist.validateArgvDefenseInDepth(argv)) {
            return json.encodeToString(
                UserServiceExecPayload(
                    exitCode = -2,
                    stdout = "",
                    stderr = "",
                    timedOut = false,
                    error = "Command rejected by UserService allowlist"
                )
            )
        }

        val boundedTimeout = timeoutMs.coerceIn(1_000L, 120_000L)
        var process: java.lang.Process? = null
        return try {
            process = ProcessBuilder(*argv).start()
            val stdoutBuilder = StringBuilder()
            val stderrBuilder = StringBuilder()
            val maxChars = 256_000

            val outThread = thread(start = true, isDaemon = true) {
                process.inputStream.bufferedReader().use { reader ->
                    val buffer = CharArray(4096)
                    var read: Int
                    while (reader.read(buffer).also { read = it } != -1) {
                        if (stdoutBuilder.length < maxChars) {
                            val remain = (maxChars - stdoutBuilder.length).coerceAtMost(read)
                            stdoutBuilder.append(buffer, 0, remain)
                        }
                    }
                }
            }
            val errThread = thread(start = true, isDaemon = true) {
                process.errorStream.bufferedReader().use { reader ->
                    val buffer = CharArray(4096)
                    var read: Int
                    while (reader.read(buffer).also { read = it } != -1) {
                        if (stderrBuilder.length < maxChars) {
                            val remain = (maxChars - stderrBuilder.length).coerceAtMost(read)
                            stderrBuilder.append(buffer, 0, remain)
                        }
                    }
                }
            }

            val finished = process.waitFor(boundedTimeout, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
            }
            outThread.join(1000)
            errThread.join(1000)

            json.encodeToString(
                UserServiceExecPayload(
                    exitCode = if (finished) process.exitValue() else -1,
                    stdout = stdoutBuilder.toString(),
                    stderr = stderrBuilder.toString(),
                    timedOut = !finished,
                    error = if (!finished) "Command timed out after ${boundedTimeout}ms" else null
                )
            )
        } catch (t: Throwable) {
            process?.destroyForcibly()
            json.encodeToString(
                UserServiceExecPayload(
                    exitCode = -3,
                    stdout = "",
                    stderr = "",
                    timedOut = false,
                    error = t.message ?: t::class.java.simpleName
                )
            )
        }
    }

    override fun destroy() {
        exitProcess(0)
    }
}
