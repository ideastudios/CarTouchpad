package com.carassistant.touchpad

import android.content.ComponentName
import android.content.Context
import android.os.Build
import androidx.annotation.StringRes
import java.util.Locale

/**
 * Multi-OEM car projection profile, inspired by CarMode's SourceProfile & vendor bootstraps.
 * Covers Xiaomi (CarWith), OPPO/OnePlus/Realme (Car+), vivo/iQOO (Jovi InCar),
 * Honor (荣耀车联), Samsung (Samsung CarLink), and a generic fallback for other Android devices.
 */
enum class CarVendorProfile(
    val modeId: Int,
    val label: String,
    @StringRes val labelRes: Int,
    val hostPackages: List<String>,
    val pluginPackages: List<String>,
    val displayKeywords: List<String>,
    val nativeEntryComponents: List<ComponentName> = emptyList()
) {
    OPPO(
        modeId = 1,
        label = "OPPO Car+ 车联",
        labelRes = R.string.vendor_oppo,
        hostPackages = listOf("com.oplus.ocar"),
        pluginPackages = listOf("com.baidu.carlife.oppo"),
        displayKeywords = listOf("com.oplus.ocar", "com.baidu.carlife.oppo", "ocar", "carplus", "oplus", "carlife"),
        nativeEntryComponents = listOf(
            ComponentName("com.oplus.ocar", "com.oplus.ocar.CarlifeActivity")
        )
    ),
    VIVO(
        modeId = 2,
        label = "vivo Jovi InCar",
        labelRes = R.string.vendor_vivo,
        hostPackages = listOf("com.vivo.car.networking", "com.vivo.carlauncher"),
        pluginPackages = listOf("com.baidu.carlife.vivo"),
        displayKeywords = listOf(
            "com.vivo.car.networking",
            "com.vivo.carlauncher",
            "com.baidu.carlife.vivo",
            "carlauncher",
            "jovi",
            "incar",
            "vivo.car",
            "carlife"
        ),
        nativeEntryComponents = listOf(
            ComponentName("com.vivo.carlauncher", "com.vivo.connectguide.activity.connect.CarLifeWlanConnectActivity")
        )
    ),
    XIAOMI(
        modeId = 3,
        label = "小米 CarWith",
        labelRes = R.string.vendor_xiaomi,
        hostPackages = listOf("com.miui.carlink"),
        pluginPackages = listOf("com.baidu.carlife.xiaomi"),
        displayKeywords = listOf("com.miui.carlink", "com.baidu.carlife.xiaomi", "carwith", "carlink", "carlife"),
        nativeEntryComponents = listOf(
            ComponentName("com.miui.carlink", "com.miui.carlink.castfwk.usb.CarlifeAdbActivity")
        )
    ),
    HONOR(
        modeId = 4,
        label = "荣耀车联",
        labelRes = R.string.vendor_honor,
        hostPackages = listOf("com.hihonor.auto"),
        pluginPackages = listOf("com.baidu.carlife.honor"),
        displayKeywords = listOf("com.hihonor.auto", "com.baidu.carlife.honor", "hihonor", "honor.auto", "carlife"),
        nativeEntryComponents = listOf(
            ComponentName("com.hihonor.auto", "com.hihonor.auto.settings.ManagerActivity"),
            ComponentName("com.hihonor.auto", "com.hihonor.auto.SupportCarListActivity")
        )
    ),
    SAMSUNG(
        modeId = 5,
        label = "三星车联",
        labelRes = R.string.vendor_samsung,
        hostPackages = listOf("com.samsung.android.carlink"),
        pluginPackages = listOf("com.samsung.android.carlink"),
        displayKeywords = listOf("com.samsung.android.carlink", "carlink", "samsung")
    ),
    GENERIC(
        modeId = 6,
        label = "通用安卓车联",
        labelRes = R.string.vendor_generic,
        hostPackages = emptyList(),
        pluginPackages = listOf("com.baidu.carlife"),
        displayKeywords = listOf("carlink", "carlife", "baiducarlife", "carwith", "ocar", "carplus", "carlauncher", "hicar", "overlay", "virtual")
    );

    fun getLabel(context: Context): String = context.getString(labelRes)

    val allPackages: List<String>
        get() = (hostPackages + pluginPackages).distinct()

    companion object {
        const val MODE_AUTO = 0

        val ALL_KNOWN_CAR_PACKAGES: List<String> = listOf(
            "com.oplus.ocar",
            "com.baidu.carlife.oppo",
            "com.vivo.car.networking",
            "com.vivo.carlauncher",
            "com.baidu.carlife.vivo",
            "com.miui.carlink",
            "com.baidu.carlife.xiaomi",
            "com.hihonor.auto",
            "com.baidu.carlife.honor",
            "com.samsung.android.carlink",
            "com.baidu.carlife"
        )

        fun detectFromDevice(
            manufacturer: String = Build.MANUFACTURER,
            brand: String = Build.BRAND
        ): CarVendorProfile {
            val m = normalize(manufacturer)
            val b = normalize(brand)
            return when {
                isVivo(m) || isVivo(b) -> VIVO
                isOppo(m) || isOppo(b) -> OPPO
                isXiaomi(m) || isXiaomi(b) -> XIAOMI
                isHonor(m) || isHonor(b) -> HONOR
                isSamsung(m) || isSamsung(b) -> SAMSUNG
                else -> GENERIC
            }
        }

        fun select(
            modeId: Int,
            manufacturer: String = Build.MANUFACTURER,
            brand: String = Build.BRAND
        ): CarVendorProfile {
            if (modeId == MODE_AUTO) {
                return detectFromDevice(manufacturer, brand)
            }
            return entries.firstOrNull { it.modeId == modeId } ?: detectFromDevice(manufacturer, brand)
        }

        private fun normalize(value: String?): String =
            value?.trim()?.lowercase(Locale.ROOT) ?: ""

        private fun isOppo(value: String): Boolean =
            value == "oppo" || value == "oplus" || value == "oneplus" || value == "realme"

        private fun isVivo(value: String): Boolean =
            value == "vivo" || value == "iqoo"

        private fun isXiaomi(value: String): Boolean =
            value == "xiaomi" || value == "redmi" || value == "poco"

        private fun isHonor(value: String): Boolean =
            value == "honor"

        private fun isSamsung(value: String): Boolean =
            value == "samsung" || value == "sec"
    }
}
