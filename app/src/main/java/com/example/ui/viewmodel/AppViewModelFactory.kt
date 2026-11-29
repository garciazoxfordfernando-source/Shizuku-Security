package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.core.common.AppContainer

class AppViewModelFactory(private val container: AppContainer) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return when {
            modelClass.isAssignableFrom(HomeAndAuditViewModel::class.java) -> {
                HomeAndAuditViewModel(container) as T
            }
            modelClass.isAssignableFrom(OptimizationViewModel::class.java) -> {
                OptimizationViewModel(container) as T
            }
            modelClass.isAssignableFrom(ControlAndEnergyViewModel::class.java) -> {
                ControlAndEnergyViewModel(container) as T
            }
            else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
