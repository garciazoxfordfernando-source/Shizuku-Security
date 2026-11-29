package com.example.core.model

data class ReinstallRule(
    val packageName: String,
    val userId: Int,
    val mode: AppControlMode,
    val originalAppLabel: String,
    val createdAt: Long,
    val updatedAt: Long
)
