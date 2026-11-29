package com.example.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
sealed interface AppRoute {
    @Serializable data object Home : AppRoute
    @Serializable data object Audit : AppRoute
    @Serializable data object Optimization : AppRoute
    @Serializable data object Energy : AppRoute
    @Serializable data object Apps : AppRoute
    @Serializable data object SleepFreeze : AppRoute
    @Serializable data object HistorySettings : AppRoute
}
