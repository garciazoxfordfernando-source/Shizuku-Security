package com.example.core.common

import android.content.Context
import android.content.pm.LauncherApps
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import com.example.core.model.ExecutionMode
import com.example.core.model.UserProfileBoundary

class MultiUserProfileHelper(private val context: Context) {

    fun getCurrentUserId(): Int {
        val uid = Process.myUid()
        return uid / 100000
    }

    fun getDetectedProfiles(executionMode: ExecutionMode): List<UserProfileBoundary> {
        val userManager = context.getSystemService(UserManager::class.java)
        val launcherApps = context.getSystemService(LauncherApps::class.java)
        val currentUserId = getCurrentUserId()

        val handles: List<UserHandle> = runCatching {
            userManager?.userProfiles ?: listOf(Process.myUserHandle())
        }.getOrDefault(listOf(Process.myUserHandle()))

        return handles.mapIndexed { idx, handle ->
            val userId = extractUserId(handle, idx, currentUserId)
            val isManaged = runCatching {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    userManager?.isManagedProfile == true && userId != currentUserId
                } else {
                    idx > 0
                }
            }.getOrDefault(idx > 0)

            val isPrimary = userId == 0 || userId == currentUserId
            val label = when {
                userId == 0 -> "Primary User (0)"
                isManaged -> "Work Profile ($userId)"
                else -> "Secondary User ($userId)"
            }
            val canControl = when {
                userId == currentUserId -> true
                executionMode == ExecutionMode.ROOT -> true
                else -> false
            }

            // Touch launcherApps to ensure profile query awareness
            runCatching { launcherApps?.getActivityList(null, handle) }

            UserProfileBoundary(
                userId = userId,
                isPrimaryUser = isPrimary,
                isManagedProfile = isManaged,
                label = label,
                canControlDirectly = canControl
            )
        }
    }

    fun isCrossUserOperationAllowed(targetUserId: Int, executionMode: ExecutionMode): Boolean {
        val currentUserId = getCurrentUserId()
        if (targetUserId == currentUserId) return true
        return executionMode == ExecutionMode.ROOT
    }

    private fun extractUserId(handle: UserHandle, fallbackIndex: Int, currentUserId: Int): Int {
        return runCatching {
            val str = handle.toString() // e.g. "UserHandle{0}" or "UserHandle{10}"
            val match = Regex("\\d+").find(str)
            match?.value?.toIntOrNull() ?: if (fallbackIndex == 0) currentUserId else fallbackIndex * 10
        }.getOrDefault(if (fallbackIndex == 0) currentUserId else fallbackIndex * 10)
    }
}
