package com.cleantv.app.data

data class TvDevice(
    val host: String,
    val port: Int = 5555,
    val name: String = "Android TV",
    val isSaved: Boolean = false
) {
    val address: String get() = "$host:$port"
}

data class TvSystemInfo(
    val model: String = "Unknown TV",
    val manufacturer: String = "",
    val androidVersion: String = "—",
    val ramTotalMb: Long = 0,
    val ramAvailableMb: Long = 0,
    val storageTotalGb: Double = 0.0,
    val storageUsedGb: Double = 0.0
) {
    val ramUsedMb: Long get() = (ramTotalMb - ramAvailableMb).coerceAtLeast(0)
    val ramUsedPercent: Int
        get() = if (ramTotalMb > 0) ((ramUsedMb * 100) / ramTotalMb).toInt().coerceIn(0, 100) else 0

    val storageUsedPercent: Int
        get() = if (storageTotalGb > 0) ((storageUsedGb * 100) / storageTotalGb).toInt().coerceIn(0, 100) else 0
}

data class TvAppInfo(
    val packageName: String,
    val displayName: String,
    val isRunning: Boolean = false
)

data class LauncherInfo(
    val componentName: String,
    val packageName: String,
    val displayName: String,
    val isDefault: Boolean,
    val isSystemStock: Boolean
)

data class CleanResult(
    val ramBeforeMb: Long,
    val ramAfterMb: Long,
    val appsStopped: Int,
    val cacheCleared: Boolean,
    val message: String
) {
    val ramFreedMb: Long get() = (ramAfterMb - ramBeforeMb).coerceAtLeast(0)
}

data class RecommendedLauncher(
    val name: String,
    val packageName: String,
    val description: String
)
