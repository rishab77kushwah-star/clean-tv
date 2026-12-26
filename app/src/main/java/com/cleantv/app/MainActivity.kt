package com.cleantv.app

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.cleantv.app.adb.AdbClient
import com.cleantv.app.adb.AdbCrypto
import com.cleantv.app.adb.TvController
import com.cleantv.app.adb.TvDiscovery
import com.cleantv.app.data.LauncherInfo
import com.cleantv.app.data.SavedTvStore
import com.cleantv.app.data.TvAppInfo
import com.cleantv.app.data.TvDevice
import com.cleantv.app.data.TvSystemInfo
import com.cleantv.app.databinding.ActivityMainBinding
import com.cleantv.app.ui.LauncherAdapter
import com.cleantv.app.ui.RecommendedLauncherAdapter
import com.cleantv.app.ui.TvAppAdapter
import com.cleantv.app.ui.TvDeviceAdapter
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var adbClient: AdbClient
    private lateinit var tvController: TvController
    private lateinit var discovery: TvDiscovery
    private lateinit var savedTvStore: SavedTvStore

    private lateinit var tvDeviceAdapter: TvDeviceAdapter
    private lateinit var tvAppAdapter: TvAppAdapter
    private lateinit var launcherAdapter: LauncherAdapter
    private lateinit var recommendedAdapter: RecommendedLauncherAdapter

    private var currentTvInfo: TvSystemInfo? = null
    private var isScanning = false
    private var isConnecting = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val crypto = AdbCrypto(applicationContext)
        adbClient = AdbClient(crypto)
        tvController = TvController(adbClient)
        discovery = TvDiscovery(applicationContext)
        savedTvStore = SavedTvStore(applicationContext)

        setupRecyclerViews()
        setupNavigation()
        setupListeners()
        loadInitialData()
    }

    private fun setupRecyclerViews() {
        tvDeviceAdapter = TvDeviceAdapter { device ->
            connectToTv(device.host, device.port, device.name)
        }
        binding.rvTvDevices.layoutManager = LinearLayoutManager(this)
        binding.rvTvDevices.adapter = tvDeviceAdapter

        tvAppAdapter = TvAppAdapter(
            onStopClick = { app -> forceStopApp(app) },
            onClearClick = { app -> confirmClearAppData(app) }
        )
        binding.rvTvApps.layoutManager = LinearLayoutManager(this)
        binding.rvTvApps.adapter = tvAppAdapter

        launcherAdapter = LauncherAdapter(
            onSetDefaultClick = { launcher -> setDefaultLauncher(launcher) },
            onDisableStockClick = { launcher -> confirmDisableStockLauncher(launcher) }
        )
        binding.rvLaunchers.layoutManager = LinearLayoutManager(this)
        binding.rvLaunchers.adapter = launcherAdapter

        recommendedAdapter = RecommendedLauncherAdapter { rec ->
            if (!ensureConnected()) return@RecommendedLauncherAdapter
            lifecycleScope.launch {
                val res = tvController.openPlayStoreApp(rec.packageName)
                if (res.isSuccess) {
                    showSnack("Opened ${rec.name} on your TV Play Store")
                } else {
                    showSnack("Could not open Play Store on TV")
                }
            }
        }
        binding.rvRecommendedLaunchers.layoutManager = LinearLayoutManager(this)
        binding.rvRecommendedLaunchers.adapter = recommendedAdapter
        recommendedAdapter.submitList(TvController.RECOMMENDED_LAUNCHERS)
    }

    private fun setupNavigation() {
        binding.bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_connect -> showSection(binding.sectionConnect)
                R.id.nav_clean -> {
                    showSection(binding.sectionClean)
                    if (adbClient.isConnected) refreshCleanerTab()
                }
                R.id.nav_home -> {
                    showSection(binding.sectionHome)
                    if (adbClient.isConnected) refreshLaunchers()
                }
            }
            true
        }
    }

    private fun showSection(target: View) {
        binding.sectionConnect.visibility = if (target == binding.sectionConnect) View.VISIBLE else View.GONE
        binding.sectionClean.visibility = if (target == binding.sectionClean) View.VISIBLE else View.GONE
        binding.sectionHome.visibility = if (target == binding.sectionHome) View.VISIBLE else View.GONE
    }

    private fun setupListeners() {
        binding.btnScanWifi.setOnClickListener { scanWifiForTvs() }

        binding.btnConnectManual.setOnClickListener {
            val host = binding.etIpAddress.text?.toString()?.trim().orEmpty()
            val port = binding.etPort.text?.toString()?.trim()?.toIntOrNull() ?: 5555
            if (host.isBlank()) {
                binding.etIpAddress.error = "Enter your TV's IP address"
                return@setOnClickListener
            }
            connectToTv(host, port)
        }

        binding.btnDisconnect.setOnClickListener {
            adbClient.disconnect()
            currentTvInfo = null
            updateConnectionUi()
            showSnack("Disconnected from TV")
        }

        binding.btnRefreshStats.setOnClickListener {
            if (ensureConnected()) refreshCleanerTab()
        }

        binding.btnDeepClean.setOnClickListener {
            if (ensureConnected()) performDeepClean()
        }

        binding.btnRefreshLaunchers.setOnClickListener {
            if (ensureConnected()) refreshLaunchers()
        }

        binding.btnTvHome.setOnClickListener {
            if (!ensureConnected()) return@setOnClickListener
            lifecycleScope.launch {
                tvController.pressHome()
                showSnack("Sent Home button to TV")
            }
        }

        binding.btnTvSettings.setOnClickListener {
            if (!ensureConnected()) return@setOnClickListener
            lifecycleScope.launch {
                tvController.openSettings()
                showSnack("Opened Settings on TV")
            }
        }

        binding.btnTvRestart.setOnClickListener {
            if (!ensureConnected()) return@setOnClickListener
            MaterialAlertDialogBuilder(this)
                .setTitle("Restart TV?")
                .setMessage("Your TV will reboot now and disconnect from Clean TV.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Restart") { _, _ ->
                    lifecycleScope.launch {
                        tvController.restartTv()
                        adbClient.disconnect()
                        updateConnectionUi()
                        showSnack("Restart command sent to TV")
                    }
                }
                .show()
        }
    }

    private fun loadInitialData() {
        val localIp = discovery.getLocalIpAddress()
        if (localIp != null) {
            val subnet = localIp.substringBeforeLast(".")
            binding.tvWifiInfo.text = "Connected Wi-Fi: $subnet.x (Phone: $localIp)"
        } else {
            binding.tvWifiInfo.text = "Connect your phone to Wi-Fi to scan for TVs"
        }

        val saved = savedTvStore.getSavedTvs()
        if (saved.isNotEmpty()) {
            tvDeviceAdapter.submitList(saved)
            binding.tvScanEmpty.visibility = View.GONE
            binding.etIpAddress.setText(saved.first().host)
        }
        updateConnectionUi()
    }

    private fun scanWifiForTvs() {
        if (isScanning) return
        val localIp = discovery.getLocalIpAddress()
        if (localIp == null) {
            showSnack("Please connect your phone to the same Wi-Fi as your TV")
            return
        }

        isScanning = true
        binding.btnScanWifi.isEnabled = false
        binding.btnScanWifi.text = "Scanning Wi-Fi..."
        binding.progressScan.visibility = View.VISIBLE
        binding.progressScan.max = 254
        binding.progressScan.progress = 0
        binding.tvScanEmpty.visibility = View.GONE

        lifecycleScope.launch {
            val found = discovery.scanSubnet(port = 5555) { done, _ ->
                runOnUiThread {
                    binding.progressScan.progress = done
                }
            }

            isScanning = false
            binding.btnScanWifi.isEnabled = true
            binding.btnScanWifi.text = "Scan Same Wi-Fi for TVs"
            binding.progressScan.visibility = View.GONE

            val merged = (found + savedTvStore.getSavedTvs())
                .distinctBy { it.address }

            if (merged.isEmpty()) {
                tvDeviceAdapter.submitList(emptyList())
                binding.tvScanEmpty.text = "No TV found on port 5555. Enable Network/USB Debugging on TV or enter IP manually."
                binding.tvScanEmpty.visibility = View.VISIBLE
            } else {
                tvDeviceAdapter.submitList(merged)
                binding.tvScanEmpty.visibility = View.GONE
                val countMsg = if (found.isNotEmpty()) "Found ${found.size} TV(s) on Wi-Fi!" else "No new TVs found (showing recent)"
                showSnack(countMsg)
            }
        }
    }

    private fun connectToTv(host: String, port: Int, fallbackName: String = "Android TV") {
        if (isConnecting) return
        isConnecting = true
        binding.btnConnectManual.isEnabled = false
        binding.btnConnectManual.text = "Connecting..."

        val authDialog = MaterialAlertDialogBuilder(this)
            .setTitle("Allow on TV Screen")
            .setMessage("Look at your TV and press \"Always allow from this computer\" → OK.")
            .setCancelable(false)
            .create()

        lifecycleScope.launch {
            val result = adbClient.connect(
                host = host,
                port = port,
                onAwaitingAuth = {
                    runOnUiThread {
                        if (!isFinishing) authDialog.show()
                    }
                }
            )

            runOnUiThread {
                if (authDialog.isShowing) authDialog.dismiss()
            }

            isConnecting = false
            binding.btnConnectManual.isEnabled = true
            binding.btnConnectManual.text = "Connect to TV"

            if (result.isSuccess) {
                val info = tvController.getSystemInfo().getOrNull()
                currentTvInfo = info
                val tvName = info?.model?.takeIf { it.isNotBlank() } ?: fallbackName
                savedTvStore.saveTv(TvDevice(host = host, port = port, name = tvName, isSaved = true))
                updateConnectionUi()
                showSnack("Connected to $tvName!")
                refreshCleanerTab()
                refreshLaunchers()
            } else {
                val err = result.exceptionOrNull()?.message ?: "Connection failed"
                MaterialAlertDialogBuilder(this@MainActivity)
                    .setTitle("Connection Failed")
                    .setMessage(err)
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }

    private fun updateConnectionUi() {
        val connected = adbClient.isConnected
        if (connected) {
            binding.statusDot.setBackgroundResource(R.drawable.dot_connected)
            binding.tvStatusLabel.text = "Connected"
            binding.tvStatusLabel.setTextColor(getColor(R.color.accent_emerald))
            binding.cardConnectedTv.visibility = View.VISIBLE

            val info = currentTvInfo
            val title = if (info != null && info.manufacturer.isNotBlank()) {
                "${info.manufacturer} ${info.model}"
            } else {
                info?.model ?: "Android TV"
            }
            binding.tvConnectedModel.text = title
            binding.tvConnectedMeta.text = "${adbClient.connectedHost}:${adbClient.connectedPort} • Android ${info?.androidVersion ?: "—"}"
        } else {
            binding.statusDot.setBackgroundResource(R.drawable.dot_disconnected)
            binding.tvStatusLabel.text = "Offline"
            binding.tvStatusLabel.setTextColor(getColor(R.color.text_secondary))
            binding.cardConnectedTv.visibility = View.GONE
            binding.tvRamLabel.text = "RAM: Connect TV to view"
            binding.tvStorageLabel.text = "Storage: Connect TV to view"
            binding.progressRam.progress = 0
            binding.progressStorage.progress = 0
            tvAppAdapter.submitList(emptyList())
            launcherAdapter.submitList(emptyList())
            binding.tvAppsEmpty.visibility = View.VISIBLE
            binding.tvLaunchersEmpty.visibility = View.VISIBLE
        }
    }

    private fun refreshCleanerTab() {
        lifecycleScope.launch {
            val infoRes = tvController.getSystemInfo()
            if (infoRes.isSuccess) {
                val info = infoRes.getOrThrow()
                currentTvInfo = info
                updateStatsUi(info)
                updateConnectionUi()
            }
            val appsRes = tvController.getUserApps()
            if (appsRes.isSuccess) {
                val apps = appsRes.getOrThrow()
                tvAppAdapter.submitList(apps)
                binding.tvAppsEmpty.visibility = if (apps.isEmpty()) View.VISIBLE else View.GONE
                if (apps.isEmpty()) {
                    binding.tvAppsEmpty.text = "No third-party user apps found on TV."
                }
            }
        }
    }

    private fun updateStatsUi(info: TvSystemInfo) {
        if (info.ramTotalMb > 0) {
            binding.tvRamLabel.text = "RAM: ${info.ramUsedMb} MB / ${info.ramTotalMb} MB used (${info.ramAvailableMb} MB free)"
            binding.progressRam.progress = info.ramUsedPercent
        }
        if (info.storageTotalGb > 0) {
            val usedStr = String.format(Locale.getDefault(), "%.1f", info.storageUsedGb)
            val totalStr = String.format(Locale.getDefault(), "%.1f", info.storageTotalGb)
            binding.tvStorageLabel.text = "Storage: $usedStr GB / $totalStr GB used"
            binding.progressStorage.progress = info.storageUsedPercent
        }
    }

    private fun performDeepClean() {
        binding.btnDeepClean.isEnabled = false
        binding.btnDeepClean.text = "Cleaning TV..."
        binding.tvCleanResult.visibility = View.GONE

        lifecycleScope.launch {
            val result = tvController.deepClean()
            binding.btnDeepClean.isEnabled = true
            binding.btnDeepClean.text = "Clean TV Now (Boost RAM & Cache)"

            if (result.isSuccess) {
                val clean = result.getOrThrow()
                binding.tvCleanResult.text = "✓ ${clean.message}"
                binding.tvCleanResult.visibility = View.VISIBLE
                showSnack(clean.message)
                refreshCleanerTab()
            } else {
                showSnack("Clean failed: ${result.exceptionOrNull()?.message}")
            }
        }
    }

    private fun forceStopApp(app: TvAppInfo) {
        lifecycleScope.launch {
            val res = tvController.forceStopApp(app.packageName)
            if (res.isSuccess) {
                showSnack("Force stopped ${app.displayName}")
            } else {
                showSnack("Failed to stop ${app.displayName}")
            }
        }
    }

    private fun confirmClearAppData(app: TvAppInfo) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Clear ${app.displayName} data?")
            .setMessage("This resets ${app.displayName} (${app.packageName}) and clears its cache/login data on the TV.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Clear Data") { _, _ ->
                lifecycleScope.launch {
                    val res = tvController.clearAppData(app.packageName)
                    if (res.isSuccess) {
                        showSnack("Cleared data for ${app.displayName}")
                    } else {
                        showSnack("Failed to clear ${app.displayName}")
                    }
                }
            }
            .show()
    }

    private fun refreshLaunchers() {
        lifecycleScope.launch {
            val res = tvController.getLaunchers()
            if (res.isSuccess) {
                val list = res.getOrThrow()
                launcherAdapter.submitList(list)
                binding.tvLaunchersEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun setDefaultLauncher(launcher: LauncherInfo) {
        if (!ensureConnected()) return
        lifecycleScope.launch {
            val res = tvController.setHomeLauncher(launcher.componentName)
            if (res.isSuccess) {
                showSnack("Switched TV home screen to ${launcher.displayName}!")
                refreshLaunchers()
            } else {
                showSnack("Could not switch launcher: ${res.exceptionOrNull()?.message}")
            }
        }
    }

    private fun confirmDisableStockLauncher(launcher: LauncherInfo) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Disable ${launcher.displayName}?")
            .setMessage("Make sure you have already installed and tested another launcher (like FLauncher). This disables the stock ad-heavy TV home screen.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Disable") { _, _ ->
                lifecycleScope.launch {
                    val res = tvController.disablePackage(launcher.packageName)
                    if (res.isSuccess) {
                        tvController.pressHome()
                        showSnack("Disabled ${launcher.displayName}")
                        refreshLaunchers()
                    } else {
                        showSnack("Failed to disable: ${res.exceptionOrNull()?.message}")
                    }
                }
            }
            .show()
    }

    private fun ensureConnected(): Boolean {
        if (!adbClient.isConnected) {
            Toast.makeText(this, "Please connect to your TV first", Toast.LENGTH_SHORT).show()
            binding.bottomNav.selectedItemId = R.id.nav_connect
            return false
        }
        return true
    }

    private fun showSnack(message: String) {
        Snackbar.make(binding.root, message, Snackbar.LENGTH_LONG)
            .setAnchorView(binding.bottomNav)
            .show()
    }

    override fun onDestroy() {
        super.onDestroy()
        adbClient.disconnect()
    }
}
