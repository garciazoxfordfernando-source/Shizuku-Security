package com.example.core.model

enum class OptimizationMode(
    val compilerFilter: String?,
    val titleKey: String,
    val tradeOffSummary: String
) {
    SPEED_PROFILE(
        compilerFilter = "speed-profile",
        titleKey = "speed-profile",
        tradeOffSummary = "Compiles frequently used code paths using runtime profiles. Balanced speed, battery, and storage impact."
    ),
    SPEED(
        compilerFilter = "speed",
        titleKey = "speed",
        tradeOffSummary = "Full ahead-of-time compilation. Maximizes peak execution speed at the cost of significantly higher storage usage and longer compile time."
    ),
    STORAGE_SAVER(
        compilerFilter = "verify",
        titleKey = "verify / quicken",
        tradeOffSummary = "Minimal bytecode verification/light optimization to reclaim disk space; cold start and runtime performance may be slightly slower."
    ),
    CACHE_CLEANUP(
        compilerFilter = null,
        titleKey = "cache-cleanup",
        tradeOffSummary = "Trims system-managed temporary caches via native pm trim-caches without modifying app user data."
    ),
    COMBINED_MAINTENANCE(
        compilerFilter = "speed-profile",
        titleKey = "combined",
        tradeOffSummary = "Performs safe cache trimming followed by profile-guided ART recompilation for outdated or unoptimized apps."
    )
}

enum class ArtCompileState {
    OPTIMIZED_PROFILE,
    OPTIMIZED_FULL,
    NEEDS_MAINTENANCE,
    UNKNOWN
}

data class ArtAppStatus(
    val packageName: String,
    val appLabel: String,
    val versionCode: Long,
    val lastUpdateTime: Long,
    val isSystemApp: Boolean,
    val currentFilter: String,
    val compileReason: String,
    val state: ArtCompileState,
    val needsReoptimization: Boolean
)

data class ArtOptimizationProgress(
    val isRunning: Boolean = false,
    val currentIndex: Int = 0,
    val totalCount: Int = 0,
    val currentPackage: String? = null,
    val currentLabel: String? = null,
    val completedPackages: Int = 0,
    val failedPackages: Int = 0
)

data class ArtOptimizationReport(
    val timestamp: Long,
    val mode: OptimizationMode,
    val inspectedCount: Int,
    val queuedCount: Int,
    val succeededCount: Int,
    val failedCount: Int,
    val skippedCount: Int,
    val spaceBeforeBytes: Long,
    val spaceAfterBytes: Long,
    val details: List<String>
)

data class StorageSummary(
    val totalBytes: Long,
    val usedBytes: Long,
    val freeBytes: Long,
    val usageStatsGranted: Boolean,
    val appEntries: List<AppStorageEntry>,
    val cleanupCandidates: List<SafeCleanupCandidate>
)

data class AppStorageEntry(
    val packageName: String,
    val appLabel: String,
    val appBytes: Long,
    val dataBytes: Long,
    val cacheBytes: Long,
    val isSystemApp: Boolean
) {
    val totalBytes: Long get() = appBytes + dataBytes + cacheBytes
}

enum class CleanupCategory {
    APP_CACHE_ACCESSIBLE,
    OLD_APK,
    TEMP_FILE,
    EMPTY_DIRECTORY,
    OBSOLETE_ART
}

data class SafeCleanupCandidate(
    val id: String,
    val path: String,
    val label: String,
    val category: CleanupCategory,
    val sizeBytes: Long,
    val canDeleteDirectly: Boolean
)
