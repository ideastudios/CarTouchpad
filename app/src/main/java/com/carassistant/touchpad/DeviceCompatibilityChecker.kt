package com.carassistant.touchpad

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build

enum class ComponentInstallStatus {
    READY,
    DISABLED,
    MISSING,
    PERMISSION_DENIED
}

data class ComponentCheckResult(
    val packageName: String,
    val role: String,
    val status: ComponentInstallStatus,
    val versionName: String? = null,
    val versionCode: Long = -1L
) {
    fun shortLabel(context: Context? = null): String = when (status) {
        ComponentInstallStatus.READY -> {
            val ver = versionName?.takeIf { it.isNotBlank() }?.let { " v$it" } ?: ""
            "$packageName$ver ✓"
        }
        ComponentInstallStatus.DISABLED -> context?.getString(R.string.compat_status_disabled, packageName)
            ?: "$packageName (已停用)"
        ComponentInstallStatus.MISSING -> context?.getString(R.string.compat_status_missing, packageName)
            ?: "$packageName (未安装)"
        ComponentInstallStatus.PERMISSION_DENIED -> context?.getString(R.string.compat_status_denied, packageName)
            ?: "$packageName (无权限读取)"
    }
}

data class EntryCheckResult(
    val component: ComponentName,
    val accessible: Boolean,
    val detail: String
)

data class DeviceEnvironmentReport(
    val manufacturer: String,
    val brand: String,
    val model: String,
    val androidRelease: String,
    val sdkInt: Int,
    val buildDisplay: String,
    val detectedVendor: CarVendorProfile,
    val activeVendor: CarVendorProfile,
    val isManualOverride: Boolean,
    val activeComponents: List<ComponentCheckResult>,
    val activeEntries: List<EntryCheckResult>,
    val installedOtherCarPackages: List<ComponentCheckResult>
) {
    val hasAnyReadyComponent: Boolean
        get() = activeComponents.any { it.status == ComponentInstallStatus.READY } ||
            installedOtherCarPackages.any { it.status == ComponentInstallStatus.READY }

    fun settingsSummary(context: Context): String {
        val overrideTag = context.getString(
            if (isManualOverride) R.string.compat_tag_manual else R.string.compat_tag_auto
        )
        val deviceLine = context.getString(
            R.string.compat_device_line,
            manufacturer,
            model,
            androidRelease,
            sdkInt
        )
        val vendorLine = context.getString(
            R.string.compat_vendor_line,
            activeVendor.getLabel(context),
            overrideTag
        )
        val separator = context.getString(R.string.compat_list_separator)

        val primaryResults = activeComponents.ifEmpty { installedOtherCarPackages }
        val compLine = if (primaryResults.isEmpty()) {
            context.getString(R.string.compat_comp_none)
        } else {
            val ready = primaryResults.filter { it.status == ComponentInstallStatus.READY }
            if (ready.isNotEmpty()) {
                val summary = ready.joinToString(separator) { comp ->
                    val ver = comp.versionName?.takeIf { it.isNotBlank() }?.let { " v$it" } ?: ""
                    "${comp.packageName}$ver"
                }
                context.getString(R.string.compat_comp_ready, summary)
            } else {
                val missing = primaryResults.joinToString(separator) { it.shortLabel(context) }
                context.getString(R.string.compat_comp_status, missing)
            }
        }
        return "$deviceLine\n$vendorLine\n$compLine"
    }
}

object DeviceCompatibilityChecker {

    fun inspect(context: Context): DeviceEnvironmentReport {
        val detected = CarVendorProfile.detectFromDevice()
        val savedMode = AppPreferences.getVendorMode(context)
        val active = CarVendorProfile.select(savedMode)
        val isOverride = savedMode != CarVendorProfile.MODE_AUTO

        val pm = context.packageManager
        val activeComponents = mutableListOf<ComponentCheckResult>()
        val checkedSet = linkedSetOf<String>()

        for (pkg in active.hostPackages) {
            if (checkedSet.add(pkg)) {
                activeComponents.add(checkPackage(pm, pkg, "主控"))
            }
        }
        for (pkg in active.pluginPackages) {
            if (checkedSet.add(pkg)) {
                activeComponents.add(checkPackage(pm, pkg, "协议组件"))
            }
        }

        val activeEntries = active.nativeEntryComponents.map { checkEntry(context, pm, it) }

        val otherInstalled = mutableListOf<ComponentCheckResult>()
        for (pkg in CarVendorProfile.ALL_KNOWN_CAR_PACKAGES) {
            if (checkedSet.contains(pkg)) continue
            val res = checkPackage(pm, pkg, "其他车联")
            if (res.status == ComponentInstallStatus.READY || res.status == ComponentInstallStatus.DISABLED) {
                otherInstalled.add(res)
            }
        }

        return DeviceEnvironmentReport(
            manufacturer = Build.MANUFACTURER ?: "unknown",
            brand = Build.BRAND ?: "unknown",
            model = Build.MODEL ?: "unknown",
            androidRelease = Build.VERSION.RELEASE ?: "unknown",
            sdkInt = Build.VERSION.SDK_INT,
            buildDisplay = Build.DISPLAY ?: "unknown",
            detectedVendor = detected,
            activeVendor = active,
            isManualOverride = isOverride,
            activeComponents = activeComponents,
            activeEntries = activeEntries,
            installedOtherCarPackages = otherInstalled
        )
    }

    fun logEnvironment(context: Context): DeviceEnvironmentReport {
        val report = inspect(context)
        TouchpadLogger.log(
            "设备环境: ${report.manufacturer}/${report.brand} ${report.model}, " +
                "Android ${report.androidRelease} (API ${report.sdkInt}), build=${report.buildDisplay}"
        )
        TouchpadLogger.log(
            "车联适配: 自动识别=${report.detectedVendor.label}, 当前生效=${report.activeVendor.label}" +
                if (report.isManualOverride) " (手动指定)" else ""
        )
        for (comp in report.activeComponents) {
            TouchpadLogger.log("  [组件:${comp.role}] ${comp.shortLabel()} (code=${comp.versionCode})")
        }
        for (entry in report.activeEntries) {
            TouchpadLogger.log("  [入口] ${entry.component.flattenToShortString()} -> ${entry.detail}")
        }
        for (other in report.installedOtherCarPackages) {
            TouchpadLogger.log("  [其他已安装] ${other.shortLabel()} (code=${other.versionCode})")
        }
        return report
    }

    @Suppress("DEPRECATION")
    private fun checkPackage(pm: PackageManager, pkg: String, role: String): ComponentCheckResult {
        return try {
            val info: PackageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
            } else {
                pm.getPackageInfo(pkg, 0)
            }
            val enabled = info.applicationInfo?.enabled == true
            val verCode = info.longVersionCode
            ComponentCheckResult(
                packageName = pkg,
                role = role,
                status = if (enabled) ComponentInstallStatus.READY else ComponentInstallStatus.DISABLED,
                versionName = info.versionName,
                versionCode = verCode
            )
        } catch (_: PackageManager.NameNotFoundException) {
            ComponentCheckResult(pkg, role, ComponentInstallStatus.MISSING)
        } catch (_: SecurityException) {
            ComponentCheckResult(pkg, role, ComponentInstallStatus.PERMISSION_DENIED)
        } catch (_: Throwable) {
            ComponentCheckResult(pkg, role, ComponentInstallStatus.MISSING)
        }
    }

    @Suppress("DEPRECATION")
    private fun checkEntry(context: Context, pm: PackageManager, component: ComponentName): EntryCheckResult {
        return try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getActivityInfo(component, PackageManager.ComponentInfoFlags.of(0))
            } else {
                pm.getActivityInfo(component, 0)
            }
            val permOk = info.permission.isNullOrEmpty() ||
                context.checkSelfPermission(info.permission) == PackageManager.PERMISSION_GRANTED
            val accessible = info.enabled && info.applicationInfo.enabled && info.exported && permOk
            val detail = "enabled=${info.enabled}, exported=${info.exported}, perm=${info.permission ?: "none"}"
            EntryCheckResult(component, accessible, detail)
        } catch (_: PackageManager.NameNotFoundException) {
            EntryCheckResult(component, false, "not found")
        } catch (e: SecurityException) {
            EntryCheckResult(component, false, "security: ${e.message}")
        } catch (t: Throwable) {
            EntryCheckResult(component, false, "error: ${t.javaClass.simpleName}")
        }
    }
}
