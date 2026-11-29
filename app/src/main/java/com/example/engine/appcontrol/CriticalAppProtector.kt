package com.example.engine.appcontrol

import android.content.pm.ApplicationInfo
import com.example.core.storage.dao.ExclusionDao

data class ProtectionDecision(
    val isProtected: Boolean,
    val isSystemProtected: Boolean,
    val tier: AppProtectionTier,
    val canDetermineSafely: Boolean,
    val reason: String?
)

class CriticalAppProtector(
    private val policyEngine: SystemProtectionPolicyEngine,
    private val exclusionDao: ExclusionDao
) {
    fun computeSystemProtectedMap(): Map<String, String> = policyEngine.computeDynamicCriticalReasons()

    suspend fun checkProtection(packageName: String, appInfo: ApplicationInfo? = null): ProtectionDecision {
        val assessment = policyEngine.evaluateAppProtection(packageName)
        if (!assessment.canDetermineSafely) {
            return ProtectionDecision(
                isProtected = true,
                isSystemProtected = true,
                tier = assessment.tier,
                canDetermineSafely = false,
                reason = "Cannot safely verify package criticality; automatic modification blocked as precaution"
            )
        }

        if (assessment.tier == AppProtectionTier.CRITICAL_COMPONENT) {
            return ProtectionDecision(
                isProtected = true,
                isSystemProtected = true,
                tier = assessment.tier,
                canDetermineSafely = true,
                reason = assessment.criticalReason
            )
        }

        val userExcluded = exclusionDao.getAll().firstOrNull { it.packageName == packageName }
        if (userExcluded != null) {
            return ProtectionDecision(
                isProtected = true,
                isSystemProtected = userExcluded.isSystemProtected,
                tier = assessment.tier,
                canDetermineSafely = true,
                reason = userExcluded.reason
            )
        }

        return ProtectionDecision(
            isProtected = false,
            isSystemProtected = false,
            tier = assessment.tier,
            canDetermineSafely = true,
            reason = null
        )
    }
}
