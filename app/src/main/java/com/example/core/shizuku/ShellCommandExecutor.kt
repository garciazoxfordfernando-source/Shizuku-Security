package com.example.core.shizuku

import android.os.DeadObjectException
import android.os.RemoteException
import com.example.core.model.ExecutionMode
import com.example.core.model.OperationOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

data class ShellExecutionResult(
    val operationId: String,
    val outcome: OperationOutcome,
    val exitCode: Int?,
    val stdout: String,
    val stderr: String,
    val errorMessage: String?,
    val executionMode: ExecutionMode,
    val timedOut: Boolean = false
)

class ShellCommandExecutor(
    private val connectionManager: ShizukuConnectionManager
) {
    private val execMutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    @androidx.annotation.VisibleForTesting
    var testExecutionHandler: ((CommandAllowlist.ShellOperation) -> ShellExecutionResult)? = null

    suspend fun execute(operation: CommandAllowlist.ShellOperation): ShellExecutionResult {
        testExecutionHandler?.let { handler ->
            return handler(operation)
        }
        val argv = try {
            operation.buildArgv().toTypedArray()
        } catch (t: Throwable) {
            return ShellExecutionResult(
                operationId = operation.id,
                outcome = OperationOutcome.BLOCKED,
                exitCode = null,
                stdout = "",
                stderr = "",
                errorMessage = t.message ?: "Command validation failed",
                executionMode = connectionManager.state.value.executionMode
            )
        }

        if (!CommandAllowlist.validateArgvDefenseInDepth(argv)) {
            return ShellExecutionResult(
                operationId = operation.id,
                outcome = OperationOutcome.BLOCKED,
                exitCode = null,
                stdout = "",
                stderr = "",
                errorMessage = "Rejected by defense-in-depth allowlist",
                executionMode = connectionManager.state.value.executionMode
            )
        }

        return execMutex.withLock {
            withContext(Dispatchers.IO) {
                connectionManager.refreshStatus()
                val connState = connectionManager.state.value
                if (!connState.isShizukuInstalled || !connState.isBinderAlive || !connState.isPermissionGranted) {
                    return@withContext ShellExecutionResult(
                        operationId = operation.id,
                        outcome = OperationOutcome.BLOCKED,
                        exitCode = null,
                        stdout = "",
                        stderr = "",
                        errorMessage = "Shizuku is unavailable or unauthorized",
                        executionMode = ExecutionMode.NONE
                    )
                }

                var service = connectionManager.getBoundServiceOrNull()
                if (service == null) {
                    connectionManager.ensureUserServiceBound()
                    repeat(15) {
                        delay(150)
                        service = connectionManager.getBoundServiceOrNull()
                        if (service != null) return@repeat
                    }
                }

                val boundService = service ?: return@withContext ShellExecutionResult(
                    operationId = operation.id,
                    outcome = OperationOutcome.SYSTEM_ERROR,
                    exitCode = null,
                    stdout = "",
                    stderr = "",
                    errorMessage = "Shizuku UserService binder could not be bound",
                    executionMode = connState.executionMode
                )

                try {
                    val rawJson = boundService.execCommand(argv, operation.timeoutMs)
                    val payload = json.decodeFromString<UserServiceExecPayload>(rawJson)
                    val outcome = when {
                        payload.timedOut -> OperationOutcome.SYSTEM_ERROR
                        payload.exitCode == 0 -> OperationOutcome.SUCCESS
                        payload.stderr.contains("Unsupported", ignoreCase = true) ||
                            payload.stderr.contains("Unknown command", ignoreCase = true) ||
                            payload.stderr.contains("No shell command", ignoreCase = true) -> OperationOutcome.UNSUPPORTED
                        payload.stderr.contains("SecurityException", ignoreCase = true) ||
                            payload.stderr.contains("Permission Denial", ignoreCase = true) ||
                            payload.stderr.contains("not allowed", ignoreCase = true) -> OperationOutcome.BLOCKED
                        else -> OperationOutcome.SYSTEM_ERROR
                    }
                    ShellExecutionResult(
                        operationId = operation.id,
                        outcome = outcome,
                        exitCode = payload.exitCode,
                        stdout = payload.stdout,
                        stderr = payload.stderr,
                        errorMessage = payload.error ?: payload.stderr.takeIf { payload.exitCode != 0 && it.isNotBlank() },
                        executionMode = connectionManager.state.value.executionMode,
                        timedOut = payload.timedOut
                    )
                } catch (c: CancellationException) {
                    throw c
                } catch (d: DeadObjectException) {
                    connectionManager.refreshStatus()
                    ShellExecutionResult(
                        operationId = operation.id,
                        outcome = OperationOutcome.SYSTEM_ERROR,
                        exitCode = null,
                        stdout = "",
                        stderr = "",
                        errorMessage = "Shizuku binder died during execution: ${d.message}",
                        executionMode = ExecutionMode.NONE
                    )
                } catch (r: RemoteException) {
                    ShellExecutionResult(
                        operationId = operation.id,
                        outcome = OperationOutcome.SYSTEM_ERROR,
                        exitCode = null,
                        stdout = "",
                        stderr = "",
                        errorMessage = "Remote IPC failure: ${r.message}",
                        executionMode = connectionManager.state.value.executionMode
                    )
                } catch (t: Throwable) {
                    ShellExecutionResult(
                        operationId = operation.id,
                        outcome = OperationOutcome.SYSTEM_ERROR,
                        exitCode = null,
                        stdout = "",
                        stderr = "",
                        errorMessage = t.message ?: t::class.java.simpleName,
                        executionMode = connectionManager.state.value.executionMode
                    )
                }
            }
        }
    }
}
