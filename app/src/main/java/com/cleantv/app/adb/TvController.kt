package com.cleantv.app.adb

import com.cleantv.app.data.CleanResult
import com.cleantv.app.data.LauncherInfo
import com.cleantv.app.data.RecommendedLauncher
import com.cleantv.app.data.TvAppInfo
import com.cleantv.app.data.TvSystemInfo
import java.util.Locale

/**
 * High-level controller wrapping ADB shell commands for cleaning Android TV,
 * inspecting RAM/storage, managing user apps, and switching the TV home screen launcher.
 */
class TvController(val adb: AdbClient) {

    suspend fun getSystemInfo(): Result<TvSystemInfo> {
        val model = adb.shell("getprop ro.product.model").getOrDefault("Android TV").ifBlank { "Android TV" }
        val manufacturer = adb.shell("getprop ro.product.manufacturer").getOrDefault("")
        val androidVer = adb.shell("getprop ro.build.version.release").getOrDefault("—")

        val memRaw = adb.shell("cat /proc/meminfo").getOrDefault("")
        var memTotalKb = 0L
        var memAvailableKb = 0L
        var memFreeKb = 0L
        memRaw.lineSequence().forEach { line ->
            when {
                line.startsWith("MemTotal:") -> memTotalKb = extractNumber(line)
                line.startsWith("MemAvailable:") -> memAvailableKb = extractNumber(line)
                line.startsWith("MemFree:") -> memFreeKb = extractNumber(line)
            }
        }
        val availKb = if (memAvailableKb > 0) memAvailableKb else memFreeKb

        val dfRaw = adb.shell("df -k /data").getOrDefault("")
        var storageTotalGb = 0.0
        var storageUsedGb = 0.0
        val dataLine = dfRaw.lines().lastOrNull { it.trim().startsWith("/") || it.contains("/data") }
        if (dataLine != null) {
            val cols = dataLine.trim().split(Regex("\\s+"))
            if (cols.size >= 4) {
                val totalKb = cols[1].toLongOrNull() ?: 0L
                val usedKb = cols[2].toLongOrNull() ?: 0L
                storageTotalGb = totalKb / (1024.0 * 1024.0)
                storageUsedGb = usedKb / (1024.0 * 1024.0)
            }
        }

        return Result.success(
            TvSystemInfo(
                model = model,
                manufacturer = manufacturer.replaceFirstChar { it.uppercase(Locale.getDefault()) },
                androidVersion = androidVer,
                ramTotalMb = memTotalKb / 1024L,
                ramAvailableMb = availKb / 1024L,
                storageTotalGb = storageTotalGb,
                storageUsedGb = storageUsedGb
            )
        )
    }

    suspend fun deepClean(): Result<CleanResult> {
        val before = getSystemInfo().getOrNull() ?: return Result.failure(Exception("Cannot read TV status"))

        // 1. Trim caches across all installed packages
        val trimOut = adb.shell("pm trim-caches 999999999999")
        val cacheCleared = trimOut.isSuccess

        // 2. Get current default home package so we don't kill the active launcher
        val homePkg = getCurrentDefaultLauncherComponent()?.substringBefore("/")

        // 3. Force stop third-party background apps
        val thirdParty = getUserApps().getOrDefault(emptyList())
        var stoppedCount = 0
        for (app in thirdParty) {
            if (app.packageName != homePkg && !PROTECTED_PACKAGES.contains(app.packageName)) {
                val res = adb.shell("am force-stop ${app.packageName}")
                if (res.isSuccess) stoppedCount++
            }
        }

        // 4. Kill background cached processes
        adb.shell("am kill-all")

        val after = getSystemInfo().getOrNull() ?: before
        val freedMb = (after.ramAvailableMb - before.ramAvailableMb).coerceAtLeast(0)
        val msg = buildString {
            append("Stopped $stoppedCount apps")
            if (cacheCleared) append(" & cleared cache")
            if (freedMb > 0) append(". Freed $freedMb MB RAM!")
        }

        return Result.success(
            CleanResult(
                ramBeforeMb = before.ramAvailableMb,
                ramAfterMb = after.ramAvailableMb,
                appsStopped = stoppedCount,
                cacheCleared = cacheCleared,
                message = msg
            )
        )
    }

    suspend fun getUserApps(): Result<List<TvAppInfo>> {
        val raw = adb.shell("pm list packages -3")
        if (raw.isFailure) return Result.failure(raw.exceptionOrNull() ?: Exception("Failed to list apps"))

        val apps = raw.getOrThrow()
            .lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("package:") }
            .map { it.removePrefix("package:").trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .map { pkg ->
                TvAppInfo(
                    packageName = pkg,
                    displayName = formatPackageName(pkg)
                )
            }
            .sortedBy { it.displayName.lowercase(Locale.getDefault()) }
            .toList()

        return Result.success(apps)
    }

    suspend fun forceStopApp(packageName: String): Result<String> {
        return adb.shell("am force-stop $packageName")
    }

    suspend fun clearAppData(packageName: String): Result<String> {
        return adb.shell("pm clear $packageName")
    }

    suspend fun getLaunchers(): Result<List<LauncherInfo>> {
        val defaultComp = getCurrentDefaultLauncherComponent()
        val raw = adb.shell("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME")
        val components = mutableListOf<String>()

        if (raw.isSuccess) {
            raw.getOrThrow().lineSequence().forEach { line ->
                val trimmed = line.trim()
                if (trimmed.contains("/") && !trimmed.startsWith("priority") && !trimmed.startsWith("Activity")) {
                    val comp = trimmed.substringAfterLast(" ").trim()
                    if (comp.contains("/") && !components.contains(comp)) {
                        components.add(comp)
                    }
                }
            }
        }

        // Fallback if query-activities returned nothing on older Android TV
        if (components.isEmpty() && defaultComp != null) {
            components.add(defaultComp)
        }

        val list = components.map { comp ->
            val pkg = comp.substringBefore("/")
            LauncherInfo(
                componentName = comp,
                packageName = pkg,
                displayName = friendlyLauncherName(pkg),
                isDefault = (defaultComp != null && (comp == defaultComp || defaultComp.startsWith("$pkg/"))),
                isSystemStock = STOCK_LAUNCHERS.contains(pkg)
            )
        }.sortedWith(compareByDescending<LauncherInfo> { it.isDefault }.thenBy { it.displayName })

        return Result.success(list)
    }

    private suspend fun getCurrentDefaultLauncherComponent(): String? {
        val out = adb.shell("cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME")
            .getOrDefault("")
        return out.lineSequence()
            .map { it.trim() }
            .lastOrNull { it.contains("/") && !it.startsWith("priority") }
    }

    suspend fun setHomeLauncher(componentName: String): Result<String> {
        val res = adb.shell("cmd package set-home-activity $componentName")
        // Also press HOME key to apply and show the new home screen right away
        adb.shell("input keyevent 3")
        return res
    }

    suspend fun disablePackage(packageName: String): Result<String> {
        return adb.shell("pm disable-user --user 0 $packageName")
    }

    suspend fun enablePackage(packageName: String): Result<String> {
        return adb.shell("pm enable $packageName")
    }

    suspend fun isPackageDisabled(packageName: String): Boolean {
        val out = adb.shell("pm list packages -d $packageName").getOrDefault("")
        return out.contains("package:$packageName")
    }

    suspend fun pressHome(): Result<String> = adb.shell("input keyevent 3")

    suspend fun openSettings(): Result<String> = adb.shell("am start -a android.settings.SETTINGS")

    suspend fun openDisplaySettings(): Result<String> = adb.shell("am start -a android.settings.DISPLAY_SETTINGS")

    suspend fun openPlayStoreApp(packageName: String): Result<String> =
        adb.shell("am start -a android.intent.action.VIEW -d \"market://details?id=$packageName\"")

    suspend fun restartTv(): Result<String> = adb.shell("reboot")

    private fun extractNumber(line: String): Long {
        return Regex("\\d+").find(line)?.value?.toLongOrNull() ?: 0L
    }

    private fun formatPackageName(pkg: String): String {
        val last = pkg.substringAfterLast(".")
        return last
            .replace("_", " ")
            .replace("-", " ")
            .replaceFirstChar { it.uppercase(Locale.getDefault()) }
    }

    private fun friendlyLauncherName(pkg: String): String = when (pkg) {
        "com.google.android.tvlauncher" -> "Android TV Home (Stock)"
        "com.google.android.apps.tv.launcherx" -> "Google TV Home (Stock)"
        "com.amazon.tv.launcher" -> "Fire TV Home (Stock)"
        "me.efesser.flauncher" -> "FLauncher (Clean)"
        "com.spocky.projengmenu" -> "Projectivy Launcher"
        "ca.dstudio.atvlauncher.free", "ca.dstudio.atvlauncher.pro" -> "ATV Launcher"
        "com.wolf.firelauncher" -> "Wolf Launcher"
        "com.google.android.leanbacklauncher" -> "Leanback Launcher"
        else -> formatPackageName(pkg)
    }

    companion object {
        val STOCK_LAUNCHERS = setOf(
            "com.google.android.tvlauncher",
            "com.google.android.apps.tv.launcherx",
            "com.amazon.tv.launcher"
        )

        private val PROTECTED_PACKAGES = setOf(
            "com.android.settings",
            "com.android.systemui",
            "com.google.android.gms",
            "com.android.vending"
        )

        val RECOMMENDED_LAUNCHERS = listOf(
            RecommendedLauncher(
                name = "FLauncher",
                packageName = "me.efesser.flauncher",
                description = "Ultra-clean, open-source, ad-free grid home screen for Android TV"
            ),
            RecommendedLauncher(
                name = "Projectivy Launcher",
                packageName = "com.spocky.projengmenu",
                description = "Smooth customizable home screen with wallpaper & row controls"
            ),
            RecommendedLauncher(
                name = "ATV Launcher",
                packageName = "ca.dstudio.atvlauncher.free",
                description = "Lightweight tile-based launcher ideal for low-RAM TVs"
            )
        )
    }
}
