package com.example.core.model

/**
 * Coherent operational states for applications managed by Shizuku Security.
 * Each state represents a mutually exclusive and verifiable state in Android:
 *
 * - ACTIVE: Package is enabled, not suspended, and currently or recently in use by the user.
 * - INACTIVE: Package is enabled and not suspended, but idle in the background without recent usage.
 * - PENDING_FREEZE: Package has been marked for restriction after exit, waiting for delay to expire.
 * - FROZEN: Package is disabled for the user via "pm disable-user".
 * - SUSPENDED: Package is suspended via "pm suspend".
 * - SLEEPING: Package is restricted via AppOps (RUN_ANY_IN_BACKGROUND) and Standby bucket.
 * - REACTIVATING: Package is actively executing temporary wake/restore without re-freezing.
 * - PROTECTED: Package is an essential Android/OEM component or user-excluded; cannot be frozen.
 */
enum class AppFreezeState {
    ACTIVE,
    INACTIVE,
    PENDING_FREEZE,
    FROZEN,
    SUSPENDED,
    SLEEPING,
    REACTIVATING,
    PROTECTED;

    val isFrozenOrSuspended: Boolean
        get() = this == FROZEN || this == SUSPENDED

    val isRestricted: Boolean
        get() = this == FROZEN || this == SUSPENDED || this == SLEEPING

    fun canTransitionTo(target: AppFreezeState): Boolean {
        if (this == target) return true
        if (this == PROTECTED) return target == PROTECTED // Protected apps never leave protected state automatically
        return when (target) {
            ACTIVE -> true
            INACTIVE -> this != PROTECTED
            PENDING_FREEZE -> this == ACTIVE || this == INACTIVE || this == REACTIVATING
            FROZEN -> this != PROTECTED && this != REACTIVATING
            SUSPENDED -> this != PROTECTED && this != REACTIVATING
            SLEEPING -> this != PROTECTED
            REACTIVATING -> this.isRestricted
            PROTECTED -> true
        }
    }
}
