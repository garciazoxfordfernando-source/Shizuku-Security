package com.example.core.model

data class ExclusionItem(
    val packageName: String,
    val reason: String,
    val isSystemProtected: Boolean,
    val addedAt: Long
)
