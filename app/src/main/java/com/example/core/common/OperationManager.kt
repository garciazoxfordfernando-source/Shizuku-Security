package com.example.core.common

import com.example.core.model.ExecutionMode
import com.example.core.model.OperationOutcome
import com.example.core.storage.OperationLogEntity
import com.example.core.storage.dao.OperationLogDao
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ManagedOperationReport(
    val outcome: OperationOutcome,
    val previousState: String,
    val newState: String,
    val exitCode: Int? = null,
    val errorMessage: String? = null
)

class OperationManager(
    private val operationLogDao: OperationLogDao
) {
    private val systemOpMutex = Mutex()
    private val activePackages = mutableSetOf<String>()
    private val activePackageLock = Any()

    suspend fun <T> runSystemOperation(
        packageName: String?,
        operationType: String,
        capabilityUsed: String,
        executionModeProvider: () -> ExecutionMode,
        timeoutMs: Long = 45_000L,
        block: suspend () -> Pair<ManagedOperationReport, T>
    ): T? {
        if (packageName != null) {
            synchronized(activePackageLock) {
                if (!activePackages.add("$operationType:$packageName")) {
                    return null
                }
            }
        }

        return try {
            kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
                systemOpMutex.withLock {
                    val (report, value) = block()
                    operationLogDao.insert(
                        OperationLogEntity(
                            timestamp = System.currentTimeMillis(),
                            packageName = packageName,
                            operationType = operationType,
                            previousState = report.previousState,
                            newState = report.newState,
                            outcome = report.outcome.name,
                            exitCode = report.exitCode,
                            errorMessage = report.errorMessage,
                            capabilityUsed = capabilityUsed,
                            executionMode = executionModeProvider().name
                        )
                    )
                    value
                }
            } ?: run {
                operationLogDao.insert(
                    OperationLogEntity(
                        timestamp = System.currentTimeMillis(),
                        packageName = packageName,
                        operationType = operationType,
                        previousState = "active",
                        newState = "timeout",
                        outcome = OperationOutcome.SYSTEM_ERROR.name,
                        exitCode = null,
                        errorMessage = "System operation timed out after ${timeoutMs}ms",
                        capabilityUsed = capabilityUsed,
                        executionMode = executionModeProvider().name
                    )
                )
                null
            }
        } catch (c: CancellationException) {
            operationLogDao.insert(
                OperationLogEntity(
                    timestamp = System.currentTimeMillis(),
                    packageName = packageName,
                    operationType = operationType,
                    previousState = "active",
                    newState = "cancelled",
                    outcome = OperationOutcome.CANCELLED.name,
                    exitCode = null,
                    errorMessage = "Operation cancelled",
                    capabilityUsed = capabilityUsed,
                    executionMode = executionModeProvider().name
                )
            )
            throw c
        } catch (e: Exception) {
            operationLogDao.insert(
                OperationLogEntity(
                    timestamp = System.currentTimeMillis(),
                    packageName = packageName,
                    operationType = operationType,
                    previousState = "active",
                    newState = "error",
                    outcome = OperationOutcome.SYSTEM_ERROR.name,
                    exitCode = null,
                    errorMessage = e.message ?: "Unexpected system operation error",
                    capabilityUsed = capabilityUsed,
                    executionMode = executionModeProvider().name
                )
            )
            null
        } finally {
            if (packageName != null) {
                synchronized(activePackageLock) {
                    activePackages.remove("$operationType:$packageName")
                }
            }
        }
    }

    suspend fun recordPassiveResult(
        packageName: String?,
        operationType: String,
        previousState: String,
        newState: String,
        outcome: OperationOutcome,
        exitCode: Int?,
        errorMessage: String?,
        capabilityUsed: String,
        executionMode: ExecutionMode
    ) {
        operationLogDao.insert(
            OperationLogEntity(
                timestamp = System.currentTimeMillis(),
                packageName = packageName,
                operationType = operationType,
                previousState = previousState,
                newState = newState,
                outcome = outcome.name,
                exitCode = exitCode,
                errorMessage = errorMessage,
                capabilityUsed = capabilityUsed,
                executionMode = executionMode.name
            )
        )
    }
}
