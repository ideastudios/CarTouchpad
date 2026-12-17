package com.carassistant.touchpad

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

object AppPreferences {
    private const val PREFS_NAME = "car_touchpad_v2_prefs"

    const val THEME_DARK = 0
    const val THEME_LIGHT = 1
    const val THEME_SYSTEM = 2

    const val CURSOR_SMALL = 0
    const val CURSOR_MEDIUM = 1
    const val CURSOR_LARGE = 2

    const val AIR_MOUSE_LOW = 0
    const val AIR_MOUSE_MEDIUM = 1
    const val AIR_MOUSE_HIGH = 2

    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_CURSOR_SIZE = "cursor_size"
    private const val KEY_NATURAL_SCROLL = "natural_scroll"
    private const val KEY_HAPTIC_ENABLED = "haptic_enabled"
    private const val KEY_AUTO_POPUP_IME = "auto_popup_ime"
    private const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
    private const val KEY_VENDOR_MODE = "vendor_mode"
    private const val KEY_AIR_MOUSE_SENSITIVITY = "air_mouse_sensitivity"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getThemeMode(context: Context): Int = prefs(context).getInt(KEY_THEME_MODE, THEME_DARK)

    fun setThemeMode(context: Context, mode: Int) {
        prefs(context).edit().putInt(KEY_THEME_MODE, mode).apply()
        applyThemeMode(mode)
    }

    fun applySavedTheme(context: Context) {
        applyThemeMode(getThemeMode(context))
    }

    fun applyThemeMode(mode: Int) {
        val nightMode = when (mode) {
            THEME_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            THEME_SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            else -> AppCompatDelegate.MODE_NIGHT_YES
        }
        AppCompatDelegate.setDefaultNightMode(nightMode)
    }

    fun getCursorSize(context: Context): Int = prefs(context).getInt(KEY_CURSOR_SIZE, CURSOR_MEDIUM)

    fun setCursorSize(context: Context, size: Int) {
        prefs(context).edit().putInt(KEY_CURSOR_SIZE, size).apply()
    }

    fun getCursorSizeDp(context: Context): Float = when (getCursorSize(context)) {
        CURSOR_SMALL -> 18f
        CURSOR_LARGE -> 32f
        else -> 24f
    }

    fun isNaturalScroll(context: Context): Boolean = prefs(context).getBoolean(KEY_NATURAL_SCROLL, true)

    fun setNaturalScroll(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_NATURAL_SCROLL, enabled).apply()
    }

    fun isHapticEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_HAPTIC_ENABLED, true)

    fun setHapticEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_HAPTIC_ENABLED, enabled).apply()
    }

    fun isAutoPopupIme(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO_POPUP_IME, true)

    fun setAutoPopupIme(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_POPUP_IME, enabled).apply()
    }

    fun isKeepScreenOn(context: Context): Boolean = prefs(context).getBoolean(KEY_KEEP_SCREEN_ON, true)

    fun setKeepScreenOn(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_KEEP_SCREEN_ON, enabled).apply()
    }

    fun getVendorMode(context: Context): Int =
        prefs(context).getInt(KEY_VENDOR_MODE, CarVendorProfile.MODE_AUTO)

    fun setVendorMode(context: Context, mode: Int) {
        prefs(context).edit().putInt(KEY_VENDOR_MODE, mode).apply()
    }

    fun getAirMouseSensitivity(context: Context): Int =
        prefs(context).getInt(KEY_AIR_MOUSE_SENSITIVITY, AIR_MOUSE_MEDIUM)

    fun setAirMouseSensitivity(context: Context, level: Int) {
        prefs(context).edit().putInt(KEY_AIR_MOUSE_SENSITIVITY, level).apply()
    }
}
