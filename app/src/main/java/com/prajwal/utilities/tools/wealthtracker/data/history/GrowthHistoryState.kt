package com.prajwal.utilities.tools.wealthtracker.data.history

sealed interface GrowthHistoryState {
    /** Price histories haven't been loaded yet. */
    data object Loading : GrowthHistoryState

    /** [refreshing] is true while price histories are being fetched again in the background. */
    data class Ready(val history: PortfolioHistory.Result, val refreshing: Boolean = false) : GrowthHistoryState
}
