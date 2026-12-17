package com.carassistant.touchpad

import android.content.Context
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Surface
import java.util.Locale

data class DisplayInfoModel(
    val display: Display,
    val displayId: Int,
    val name: String,
    val width: Int,
    val height: Int,
    val refreshRate: Float,
    val state: Int
) {
    val isDefault: Boolean
        get() = displayId == Display.DEFAULT_DISPLAY

    val area: Long
        get() = width.toLong() * height.toLong()

    fun summary(): String {
        val role = if (isDefault) "主屏" else "副屏"
        return "id=$displayId [$role] name=\"$name\" ${width}x${height} @${"%.1f".format(refreshRate)}Hz state=$state"
    }
}

object DisplayHelper {
    private val GENERIC_CAR_KEYWORDS = listOf(
        "com.miui.carlink",
        "com.oplus.ocar",
        "com.vivo.car.networking",
        "com.vivo.carlauncher",
        "com.hihonor.auto",
        "com.samsung.android.carlink",
        "com.baidu.carlife",
        "carwith",
        "carlife",
        "baiducarlife",
        "carlink",
        "ocar",
        "carplus",
        "carlauncher",
        "hihonor",
        "hicar",
        "overlay",
        "virtual"
    )
    private val EXCLUDED_KEYWORDS = listOf("minimap", "aod", "subdisplay", "cover_screen")

    fun listDisplays(context: Context): List<DisplayInfoModel> {
        val displayManager = context.getSystemService(DisplayManager::class.java) ?: return emptyList()
        return displayManager.displays.map { display ->
            val (w, h) = resolveDisplaySize(display)
            DisplayInfoModel(
                display = display,
                displayId = display.displayId,
                name = display.name ?: "unknown",
                width = w,
                height = h,
                refreshRate = display.refreshRate,
                state = display.state
            )
        }
    }

    fun findTargetSecondaryDisplay(
        context: Context,
        windowPackagesByDisplay: Map<Int, Set<String>> = emptyMap()
    ): DisplayInfoModel? {
        val secondaryDisplays = listDisplays(context).filter { !it.isDefault }
        if (secondaryDisplays.isEmpty()) return null

        val nonExcluded = secondaryDisplays.filter { info ->
            val lower = info.name.lowercase(Locale.ROOT)
            EXCLUDED_KEYWORDS.none { lower.contains(it) }
        }
        val filtered = nonExcluded.ifEmpty { secondaryDisplays }
        val activeOnly = filtered.filter { it.state == Display.STATE_ON }
        val candidates = activeOnly.ifEmpty { filtered }

        val profile = CarVendorProfile.select(AppPreferences.getVendorMode(context))
        val hostPackages = profile.hostPackages.map { it.lowercase(Locale.ROOT) }.toSet()
        val vendorPackages = profile.allPackages.map { it.lowercase(Locale.ROOT) }.toSet()
        val allKnownCarPackages = CarVendorProfile.ALL_KNOWN_CAR_PACKAGES.map { it.lowercase(Locale.ROOT) }.toSet()

        /**
         * Picks the real primary car container display from a matched list.
         * Crucial for Xiaomi CarWith / parallel-window OEMs where an embedded 3rd-party app child
         * display (e.g. WeChat at 2916x1800) can have a LARGER pixel area than the actual primary
         * car container display (e.g. 1920x1080 hosting HomeActivity + Dock):
         *   1. Prefer the display hosting the OEM's car launcher/host package (e.g. com.miui.carlink).
         *   2. Break ties by SMALLEST displayId (the container display is created first on connect).
         */
        fun pickPrimaryContainer(matches: List<DisplayInfoModel>): DisplayInfoModel? {
            if (matches.size <= 1) return matches.firstOrNull()
            if (hostPackages.isNotEmpty() && windowPackagesByDisplay.isNotEmpty()) {
                val hostingCarUi = matches.filter { info ->
                    val pkgs = windowPackagesByDisplay[info.displayId].orEmpty()
                    pkgs.any { it.lowercase(Locale.ROOT) in hostPackages }
                }
                if (hostingCarUi.isNotEmpty()) {
                    return hostingCarUi.minByOrNull { it.displayId }
                }
            }
            return matches.minByOrNull { it.displayId }
        }

        // Tier 1: Display name matches the active OEM's car-link packages or keywords.
        for (keyword in profile.displayKeywords) {
            val matches = candidates.filter { it.name.lowercase(Locale.ROOT).contains(keyword) }
            if (matches.isNotEmpty()) {
                return pickPrimaryContainer(matches)
            }
        }

        // Tier 2: Active accessibility windows on the display belong to the active OEM's car-link packages.
        if (vendorPackages.isNotEmpty() && windowPackagesByDisplay.isNotEmpty()) {
            val matches = candidates.filter { info ->
                val pkgs = windowPackagesByDisplay[info.displayId].orEmpty()
                pkgs.any { pkg -> pkg.lowercase(Locale.ROOT) in vendorPackages }
            }
            if (matches.isNotEmpty()) {
                return pickPrimaryContainer(matches)
            }
        }

        // Tier 3: Display name matches any known cross-OEM car-link package or generic projection keyword.
        for (keyword in GENERIC_CAR_KEYWORDS) {
            val matches = candidates.filter { it.name.lowercase(Locale.ROOT).contains(keyword) }
            if (matches.isNotEmpty()) {
                return pickPrimaryContainer(matches)
            }
        }

        // Tier 4: Active accessibility windows on the display belong to any known car-link package.
        if (windowPackagesByDisplay.isNotEmpty()) {
            val matches = candidates.filter { info ->
                val pkgs = windowPackagesByDisplay[info.displayId].orEmpty()
                pkgs.any { pkg ->
                    val lower = pkg.lowercase(Locale.ROOT)
                    lower in allKnownCarPackages || lower.contains("carlife") || lower.contains("carlink")
                }
            }
            if (matches.isNotEmpty()) {
                return pickPrimaryContainer(matches)
            }
        }

        // Tier 5: Fallback to largest active secondary display.
        return candidates.maxByOrNull { it.area }
    }

    fun isSameCarFamilyDisplay(
        child: DisplayInfoModel,
        parent: DisplayInfoModel,
        profile: CarVendorProfile
    ): Boolean {
        if (child.name == parent.name) return true
        val childLower = child.name.lowercase(Locale.ROOT)
        val parentLower = parent.name.lowercase(Locale.ROOT)
        val matchesVendor = profile.displayKeywords.any { childLower.contains(it) } &&
            profile.displayKeywords.any { parentLower.contains(it) }
        return matchesVendor
    }

    @Suppress("DEPRECATION")
    private fun resolveDisplaySize(display: Display): Pair<Int, Int> {
        return try {
            val size = Point()
            display.getRealSize(size)
            if (size.x > 0 && size.y > 0) {
                size.x to size.y
            } else {
                val mode = display.mode
                val rotated = display.rotation == Surface.ROTATION_90 || display.rotation == Surface.ROTATION_270
                if (rotated) mode.physicalHeight to mode.physicalWidth else mode.physicalWidth to mode.physicalHeight
            }
        } catch (_: Throwable) {
            display.mode.physicalWidth to display.mode.physicalHeight
        }
    }
}
