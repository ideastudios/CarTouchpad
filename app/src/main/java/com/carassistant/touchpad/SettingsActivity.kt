package com.carassistant.touchpad

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.format.Formatter
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetDialog

class SettingsActivity : AppCompatActivity() {

    private lateinit var tvDeviceStatus: TextView
    private lateinit var tvSystemCompat: TextView
    private lateinit var btnSelectVendor: Button
    private lateinit var btnBatteryOptimization: Button
    private lateinit var optThemeDark: TextView
    private lateinit var optThemeLight: TextView
    private lateinit var optThemeSystem: TextView
    private lateinit var optCursorSmall: TextView
    private lateinit var optCursorMedium: TextView
    private lateinit var optCursorLarge: TextView
    private lateinit var optAirMouseLow: TextView
    private lateinit var optAirMouseMedium: TextView
    private lateinit var optAirMouseHigh: TextView
    private lateinit var tvAppVersion: TextView
    private lateinit var tvUpdateStatus: TextView
    private lateinit var btnCheckUpdate: Button
    private lateinit var btnOpenReleases: Button
    private lateinit var tvToggleDiagnostics: TextView
    private lateinit var diagnosticsContainer: LinearLayout
    private lateinit var tvLog: TextView
    private lateinit var scrollLog: ScrollView

    private val logListener: (String) -> Unit = { content ->
        if (!isFinishing && !isDestroyed) {
            tvLog.text = content
            scrollLog.post {
                if (!isFinishing && !isDestroyed) {
                    scrollLog.fullScroll(View.FOCUS_DOWN)
                }
            }
        }
    }

    private val stateListener: () -> Unit = {
        if (!isFinishing && !isDestroyed) {
            updateDeviceStatus()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        tvDeviceStatus = findViewById(R.id.tvDeviceStatus)
        tvSystemCompat = findViewById(R.id.tvSystemCompat)
        btnSelectVendor = findViewById(R.id.btnSelectVendor)
        btnBatteryOptimization = findViewById(R.id.btnBatteryOptimization)
        optThemeDark = findViewById(R.id.optThemeDark)
        optThemeLight = findViewById(R.id.optThemeLight)
        optThemeSystem = findViewById(R.id.optThemeSystem)
        optCursorSmall = findViewById(R.id.optCursorSmall)
        optCursorMedium = findViewById(R.id.optCursorMedium)
        optCursorLarge = findViewById(R.id.optCursorLarge)
        optAirMouseLow = findViewById(R.id.optAirMouseLow)
        optAirMouseMedium = findViewById(R.id.optAirMouseMedium)
        optAirMouseHigh = findViewById(R.id.optAirMouseHigh)
        tvAppVersion = findViewById(R.id.tvAppVersion)
        tvUpdateStatus = findViewById(R.id.tvUpdateStatus)
        btnCheckUpdate = findViewById(R.id.btnCheckUpdate)
        btnOpenReleases = findViewById(R.id.btnOpenReleases)
        tvToggleDiagnostics = findViewById(R.id.tvToggleDiagnostics)
        diagnosticsContainer = findViewById(R.id.diagnosticsContainer)
        tvLog = findViewById(R.id.tvLog)
        scrollLog = findViewById(R.id.scrollLog)

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }

        findViewById<Button>(R.id.btnOpenAccessibility).setOnClickListener {
            openSystemSettingsSafely(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                getString(R.string.toast_cannot_open_accessibility)
            )
        }

        findViewById<Button>(R.id.btnRefreshDisplays).setOnClickListener {
            DeviceCompatibilityChecker.logEnvironment(this)
            val service = CarTouchpadAccessibilityService.instance
            if (service != null) {
                service.refreshTargetDisplay(recenter = false)
            } else {
                val displays = DisplayHelper.listDisplays(this)
                TouchpadLogger.log("枚举屏幕共 ${displays.size} 块（无障碍未开启）:")
                displays.forEach { TouchpadLogger.log("  • ${it.summary()}") }
            }
            updateDeviceStatus()
        }

        btnSelectVendor.setOnClickListener {
            showVendorSelectionDialog()
        }

        btnBatteryOptimization.setOnClickListener {
            requestOrOpenBatteryOptimizationSettings()
        }

        findViewById<TextView>(R.id.btnAccessibilityGuide).setOnClickListener {
            showAccessibilityGuideSheet()
        }

        setupThemeSelector()
        setupCursorSizeSelector()
        setupAirMouseSensitivitySelector()
        setupSwitches()
        setupUpdateSection()
        setupDiagnostics()

        TouchpadLogger.addListener(logListener)
        CarTouchpadAccessibilityService.addStateListener(stateListener)
        updateDeviceStatus()
    }

    override fun onResume() {
        super.onResume()
        updateDeviceStatus()
    }

    override fun onDestroy() {
        super.onDestroy()
        TouchpadLogger.removeListener(logListener)
        CarTouchpadAccessibilityService.removeStateListener(stateListener)
    }

    private fun setupThemeSelector() {
        refreshThemeSelectorUi()
        optThemeDark.setOnClickListener { selectTheme(AppPreferences.THEME_DARK) }
        optThemeLight.setOnClickListener { selectTheme(AppPreferences.THEME_LIGHT) }
        optThemeSystem.setOnClickListener { selectTheme(AppPreferences.THEME_SYSTEM) }
    }

    private fun selectTheme(mode: Int) {
        if (AppPreferences.getThemeMode(this) == mode) return
        AppPreferences.setThemeMode(this, mode)
        refreshThemeSelectorUi()
    }

    private fun refreshThemeSelectorUi() {
        val current = AppPreferences.getThemeMode(this)
        styleSegment(optThemeDark, current == AppPreferences.THEME_DARK)
        styleSegment(optThemeLight, current == AppPreferences.THEME_LIGHT)
        styleSegment(optThemeSystem, current == AppPreferences.THEME_SYSTEM)
    }

    private fun setupCursorSizeSelector() {
        refreshCursorSizeUi()
        optCursorSmall.setOnClickListener { selectCursorSize(AppPreferences.CURSOR_SMALL) }
        optCursorMedium.setOnClickListener { selectCursorSize(AppPreferences.CURSOR_MEDIUM) }
        optCursorLarge.setOnClickListener { selectCursorSize(AppPreferences.CURSOR_LARGE) }
    }

    private fun selectCursorSize(size: Int) {
        AppPreferences.setCursorSize(this, size)
        refreshCursorSizeUi()
        CarTouchpadAccessibilityService.instance?.reloadCursorSize()
    }

    private fun refreshCursorSizeUi() {
        val current = AppPreferences.getCursorSize(this)
        styleSegment(optCursorSmall, current == AppPreferences.CURSOR_SMALL)
        styleSegment(optCursorMedium, current == AppPreferences.CURSOR_MEDIUM)
        styleSegment(optCursorLarge, current == AppPreferences.CURSOR_LARGE)
    }

    private fun setupAirMouseSensitivitySelector() {
        refreshAirMouseSensitivityUi()
        optAirMouseLow.setOnClickListener { selectAirMouseSensitivity(AppPreferences.AIR_MOUSE_LOW) }
        optAirMouseMedium.setOnClickListener { selectAirMouseSensitivity(AppPreferences.AIR_MOUSE_MEDIUM) }
        optAirMouseHigh.setOnClickListener { selectAirMouseSensitivity(AppPreferences.AIR_MOUSE_HIGH) }
    }

    private fun selectAirMouseSensitivity(level: Int) {
        AppPreferences.setAirMouseSensitivity(this, level)
        refreshAirMouseSensitivityUi()
    }

    private fun refreshAirMouseSensitivityUi() {
        val current = AppPreferences.getAirMouseSensitivity(this)
        styleSegment(optAirMouseLow, current == AppPreferences.AIR_MOUSE_LOW)
        styleSegment(optAirMouseMedium, current == AppPreferences.AIR_MOUSE_MEDIUM)
        styleSegment(optAirMouseHigh, current == AppPreferences.AIR_MOUSE_HIGH)
    }

    private fun styleSegment(view: TextView, selected: Boolean) {
        if (selected) {
            view.setBackgroundResource(R.drawable.bg_segmented_active)
            view.setTextColor(ContextCompat.getColor(this, R.color.accent_on_primary))
            view.paint.isFakeBoldText = true
        } else {
            view.background = null
            view.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            view.paint.isFakeBoldText = false
        }
        view.invalidate()
    }

    private fun setupSwitches() {
        val switchKeepScreenOn = findViewById<SwitchCompat>(R.id.switchKeepScreenOn)
        val switchNaturalScroll = findViewById<SwitchCompat>(R.id.switchNaturalScroll)
        val switchHaptic = findViewById<SwitchCompat>(R.id.switchHaptic)
        val switchAutoIme = findViewById<SwitchCompat>(R.id.switchAutoIme)

        switchKeepScreenOn.isChecked = AppPreferences.isKeepScreenOn(this)
        switchNaturalScroll.isChecked = AppPreferences.isNaturalScroll(this)
        switchHaptic.isChecked = AppPreferences.isHapticEnabled(this)
        switchAutoIme.isChecked = AppPreferences.isAutoPopupIme(this)

        switchKeepScreenOn.setOnCheckedChangeListener { _, checked ->
            AppPreferences.setKeepScreenOn(this, checked)
        }
        switchNaturalScroll.setOnCheckedChangeListener { _, checked ->
            AppPreferences.setNaturalScroll(this, checked)
        }
        switchHaptic.setOnCheckedChangeListener { _, checked ->
            AppPreferences.setHapticEnabled(this, checked)
        }
        switchAutoIme.setOnCheckedChangeListener { _, checked ->
            AppPreferences.setAutoPopupIme(this, checked)
        }
    }

    private fun setupUpdateSection() {
        tvAppVersion.text = "v${BuildConfig.VERSION_NAME}"

        btnCheckUpdate.setOnClickListener {
            checkForUpdates()
        }

        btnOpenReleases.setOnClickListener {
            if (!GitHubUpdateChecker.isRepoConfigured()) {
                showRepoNotConfiguredDialog()
            } else {
                openUrlInBrowser(GitHubUpdateChecker.getReleasesPageUrl())
            }
        }
    }

    private fun checkForUpdates() {
        btnCheckUpdate.isEnabled = false
        btnCheckUpdate.setText(R.string.btn_checking_update)
        tvUpdateStatus.setText(R.string.update_status_checking)

        GitHubUpdateChecker.checkLatestRelease { result ->
            if (isFinishing || isDestroyed) return@checkLatestRelease

            btnCheckUpdate.isEnabled = true
            btnCheckUpdate.setText(R.string.btn_check_update)

            when (result) {
                is GitHubUpdateChecker.CheckResult.UpdateAvailable -> {
                    tvUpdateStatus.text = getString(
                        R.string.update_status_available,
                        result.release.versionName
                    )
                    showUpdateAvailableDialog(result.currentVersion, result.release)
                }
                is GitHubUpdateChecker.CheckResult.UpToDate -> {
                    tvUpdateStatus.text = getString(
                        R.string.update_status_up_to_date,
                        result.currentVersion
                    )
                    Toast.makeText(
                        this,
                        getString(R.string.toast_already_up_to_date, result.currentVersion),
                        Toast.LENGTH_SHORT
                    ).show()
                }
                GitHubUpdateChecker.CheckResult.RepoNotConfigured -> {
                    tvUpdateStatus.setText(R.string.update_status_not_configured)
                    showRepoNotConfiguredDialog()
                }
                is GitHubUpdateChecker.CheckResult.NoReleaseFound -> {
                    tvUpdateStatus.setText(R.string.update_status_no_release)
                    showUpdateFallbackDialog(
                        getString(R.string.update_no_release_message),
                        result.releasesPageUrl
                    )
                }
                is GitHubUpdateChecker.CheckResult.RateLimited -> {
                    tvUpdateStatus.setText(R.string.update_status_rate_limited)
                    showUpdateFallbackDialog(
                        getString(R.string.update_rate_limited_message),
                        result.releasesPageUrl
                    )
                }
                is GitHubUpdateChecker.CheckResult.Error -> {
                    tvUpdateStatus.setText(R.string.update_status_error)
                    showUpdateFallbackDialog(
                        getString(R.string.update_network_error_message, result.message),
                        result.releasesPageUrl
                    )
                }
            }
        }
    }

    private fun showUpdateAvailableDialog(
        currentVersion: String,
        release: GitHubUpdateChecker.ReleaseInfo
    ) {
        val messageBuilder = StringBuilder()
        messageBuilder.append(
            getString(R.string.update_dialog_version_line, currentVersion, release.versionName)
        )
        if (!release.apkName.isNullOrBlank()) {
            val sizeText = if (release.apkSizeBytes > 0L) {
                Formatter.formatShortFileSize(this, release.apkSizeBytes)
            } else {
                "APK"
            }
            messageBuilder.append("\n")
            messageBuilder.append(
                getString(R.string.update_dialog_apk_line, release.apkName, sizeText)
            )
        }
        messageBuilder.append("\n\n")
        messageBuilder.append(
            release.changelog.ifBlank { getString(R.string.update_dialog_no_notes) }
        )

        val builder = AlertDialog.Builder(this)
            .setTitle(getString(R.string.update_dialog_title, release.versionName))
            .setMessage(messageBuilder.toString())
            .setNegativeButton(R.string.update_action_later, null)

        val apkUrl = release.apkDownloadUrl
        if (!apkUrl.isNullOrBlank()) {
            builder.setPositiveButton(R.string.update_action_download_apk) { _, _ ->
                openUrlInBrowser(apkUrl)
            }
            builder.setNeutralButton(R.string.update_action_open_release) { _, _ ->
                openUrlInBrowser(release.htmlUrl)
            }
        } else {
            builder.setPositiveButton(R.string.update_action_open_release) { _, _ ->
                openUrlInBrowser(release.htmlUrl)
            }
        }

        builder.show()
    }

    private fun showRepoNotConfiguredDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.update_not_configured_title)
            .setMessage(R.string.update_not_configured_message)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun showUpdateFallbackDialog(message: String, releasesPageUrl: String) {
        AlertDialog.Builder(this)
            .setTitle(R.string.update_error_title)
            .setMessage(message)
            .setPositiveButton(R.string.update_action_open_release) { _, _ ->
                openUrlInBrowser(releasesPageUrl)
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun openUrlInBrowser(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        openSystemSettingsSafely(intent, getString(R.string.toast_cannot_open_browser))
    }

    private fun setupDiagnostics() {
        tvToggleDiagnostics.setOnClickListener {
            val expanded = diagnosticsContainer.visibility == View.VISIBLE
            diagnosticsContainer.visibility = if (expanded) View.GONE else View.VISIBLE
            tvToggleDiagnostics.setText(
                if (expanded) R.string.section_diagnostics_collapsed else R.string.section_diagnostics_expanded
            )
        }

        findViewById<Button>(R.id.btnTestClickCenter).setOnClickListener {
            CarTouchpadAccessibilityService.instance?.dispatchClickAtCenter()
                ?: TouchpadLogger.error("无障碍服务未开启")
        }

        findViewById<Button>(R.id.btnClearLog).setOnClickListener {
            TouchpadLogger.clear()
        }
    }

    private fun showAccessibilityGuideSheet() {
        val dialog = BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.dialog_accessibility_guide, null)
        val detected = CarVendorProfile.detectFromDevice()

        val tvStep2Title = view.findViewById<TextView>(R.id.tvGuideStep2Title)
        val tvStep2Body = view.findViewById<TextView>(R.id.tvGuideStep2Body)
        tvStep2Title.text = getString(R.string.guide_step2_title_format, detected.getLabel(this))
        tvStep2Body.setText(
            when (detected) {
                CarVendorProfile.XIAOMI -> R.string.guide_step2_body_xiaomi
                CarVendorProfile.OPPO -> R.string.guide_step2_body_oppo
                CarVendorProfile.VIVO -> R.string.guide_step2_body_vivo
                CarVendorProfile.HONOR -> R.string.guide_step2_body_honor
                CarVendorProfile.SAMSUNG -> R.string.guide_step2_body_samsung
                CarVendorProfile.GENERIC -> R.string.guide_step2_body_default
            }
        )

        view.findViewById<Button>(R.id.btnGuideAppInfo).setOnClickListener {
            dialog.dismiss()
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", packageName, null)
            }
            openSystemSettingsSafely(intent, getString(R.string.toast_cannot_open_app_info))
        }

        view.findViewById<Button>(R.id.btnGuideOpenAccessibility).setOnClickListener {
            dialog.dismiss()
            openSystemSettingsSafely(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                getString(R.string.toast_cannot_open_accessibility)
            )
        }

        dialog.setContentView(view)
        dialog.show()
    }

    private fun showVendorSelectionDialog() {
        val detected = CarVendorProfile.detectFromDevice()
        val modes = listOf(
            CarVendorProfile.MODE_AUTO to getString(R.string.vendor_dialog_auto_format, detected.getLabel(this)),
            CarVendorProfile.XIAOMI.modeId to CarVendorProfile.XIAOMI.getLabel(this),
            CarVendorProfile.OPPO.modeId to getString(R.string.vendor_dialog_oppo_note, CarVendorProfile.OPPO.getLabel(this)),
            CarVendorProfile.VIVO.modeId to getString(R.string.vendor_dialog_vivo_note, CarVendorProfile.VIVO.getLabel(this)),
            CarVendorProfile.HONOR.modeId to CarVendorProfile.HONOR.getLabel(this),
            CarVendorProfile.SAMSUNG.modeId to CarVendorProfile.SAMSUNG.getLabel(this),
            CarVendorProfile.GENERIC.modeId to CarVendorProfile.GENERIC.getLabel(this)
        )
        val currentMode = AppPreferences.getVendorMode(this)
        val checkedIndex = modes.indexOfFirst { it.first == currentMode }.coerceAtLeast(0)
        val labels = modes.map { it.second }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle(R.string.vendor_dialog_title)
            .setSingleChoiceItems(labels, checkedIndex) { dialog, which ->
                val selectedMode = modes[which].first
                AppPreferences.setVendorMode(this, selectedMode)
                DeviceCompatibilityChecker.logEnvironment(this)
                CarTouchpadAccessibilityService.instance?.refreshTargetDisplay(recenter = false)
                updateDeviceStatus()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun isIgnoringBatteryOptimizations(): Boolean {
        val powerManager = getSystemService(PowerManager::class.java) ?: return false
        return powerManager.isIgnoringBatteryOptimizations(packageName)
    }

    private fun requestOrOpenBatteryOptimizationSettings() {
        val alreadyIgnoring = isIgnoringBatteryOptimizations()
        if (!alreadyIgnoring) {
            val requestIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            if (tryStartActivity(requestIntent)) {
                return
            }
        }

        if (tryStartActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) {
            if (alreadyIgnoring) {
                Toast.makeText(this, R.string.toast_battery_optimization_already_enabled, Toast.LENGTH_SHORT).show()
            }
            return
        }

        val appInfoIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
        }
        openSystemSettingsSafely(appInfoIntent, getString(R.string.toast_cannot_open_battery_settings))
    }

    private fun tryStartActivity(intent: Intent): Boolean {
        return try {
            startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    private fun openSystemSettingsSafely(intent: Intent, fallbackMsg: String) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, fallbackMsg, Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateDeviceStatus() {
        val service = CarTouchpadAccessibilityService.instance
        val serviceText = getString(
            if (service != null) R.string.status_service_connected else R.string.status_service_disconnected
        )
        val target = service?.targetDisplayInfo ?: DisplayHelper.findTargetSecondaryDisplay(this)
        val displayText = if (target != null) {
            "${target.name}  (id=${target.displayId}, ${target.width}×${target.height})"
        } else {
            getString(R.string.status_display_not_detected)
        }
        val keepAliveText = getString(
            if (CarKeepAliveService.isRunning || CarKeepAliveService.shouldKeepAlive()) {
                R.string.status_keep_alive_active
            } else {
                R.string.status_keep_alive_standby
            }
        )
        tvDeviceStatus.text = getString(R.string.device_status_format, serviceText, displayText, keepAliveText)

        btnBatteryOptimization.setText(
            if (isIgnoringBatteryOptimizations()) {
                R.string.btn_battery_optimization_on
            } else {
                R.string.btn_battery_optimization_off
            }
        )

        val report = DeviceCompatibilityChecker.inspect(this)
        tvSystemCompat.text = report.settingsSummary(this)
        val modeLabel = if (report.isManualOverride) {
            report.activeVendor.getLabel(this)
        } else {
            getString(R.string.vendor_mode_auto_prefix, report.activeVendor.getLabel(this))
        }
        btnSelectVendor.text = getString(R.string.btn_select_vendor_format, modeLabel)
    }
}
