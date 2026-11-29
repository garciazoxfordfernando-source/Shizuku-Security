package com.example.core.model

enum class OperationOutcome {
    SUCCESS,
    PARTIAL,
    BLOCKED,
    UNSUPPORTED,
    CANCELLED,
    SYSTEM_ERROR
}

data class OperationLogEntry(
    val id: Long = 0,
    val timestamp: Long,
    val packageName: String?,
    val operationType: String,
    val previousState: String,
    val newState: String,
    val outcome: OperationOutcome,
    val exitCode: Int?,
    val errorMessage: String?,
    val capabilityUsed: String,
    val executionMode: ExecutionMode
)
