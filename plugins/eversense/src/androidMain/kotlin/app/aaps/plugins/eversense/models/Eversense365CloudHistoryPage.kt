package app.aaps.plugins.eversense.models

data class Eversense365CloudHistoryPage(
    val lastAvailable: Int,
    val lastRecord: Int? = null,
    val readings: List<EversenseCGMResult> = emptyList()
)
