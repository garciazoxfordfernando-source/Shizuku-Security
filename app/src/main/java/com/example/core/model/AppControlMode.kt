package com.example.core.model

import kotlinx.serialization.Serializable

enum class AppControlMode {
    SLEEP,
    FREEZE_SUSPEND,
    FREEZE_DISABLE
}

@Serializable
data class OriginalAppStateSnapshot(
    val packageName: String,
    val userId: Int,
    val wasEnabled: Boolean,
    val enabledSetting: Int,
    val wasSuspended: Boolean,
    val originalStandbyBucket: String? = null,
    val originalInactive: Boolean? = null,
    val originalAppOps: Map<String, String> = emptyMap(),
    val capturedAt: Long
)

data class UserProfileBoundary(
    val userId: Int,
    val isPrimaryUser: Boolean,
    val isManagedProfile: Boolean,
    val label: String,
    val canControlDirectly: Boolean
)

enum class DozePhase {
    ACTIVE,
    INACTIVE,
    IDLE_PENDING,
    SENSING,
    LOCATING,
    IDLE,
    IDLE_MAINTENANCE,
    UNKNOWN
}

data class DozeStatusInfo(
    val deepState: DozePhase = DozePhase.UNKNOWN,
    val lightState: DozePhase = DozePhase.UNKNOWN,
    val isDeepEnabled: Boolean = false,
    val isLightEnabled: Boolean = false,
    val isForcedIdle: Boolean = false,
    val whitelistedPackages: List<String> = emptyList(),
    val protectedWhitelistPackages: Map<String, String> = emptyMap(),
    val rawSummary: String = "",
    val capabilityNote: String = ""
)

enum class StandbyBucket(val cliValue: String, val code: Int) {
    ACTIVE("active", 10),
    WORKING_SET("working_set", 20),
    FREQUENT("frequent", 30),
    RARE("rare", 40),
    RESTRICTED("restricted", 45),
    NEVER("never", 50),
    UNKNOWN("unknown", -1);

    companion object {
        fun fromCode(code: Int): StandbyBucket = entries.firstOrNull { it.code == code } ?: UNKNOWN
        fun fromCli(raw: String): StandbyBucket {
            val clean = raw.trim().lowercase()
            return entries.firstOrNull { it.cliValue == clean }
                ?: clean.toIntOrNull()?.let { fromCode(it) }
                ?: UNKNOWN
        }
    }
}

data class AppStandbyEntry(
    val packageName: String,
    val appLabel: String,
    val currentBucket: StandbyBucket,
    val isInactive: Boolean?,
    val lastTimeUsedMs: Long,
    val totalForegroundTimeMs: Long,
    val recommendedBucket: StandbyBucket?,
    val recommendationReason: String?,
    val isProtected: Boolean
)
