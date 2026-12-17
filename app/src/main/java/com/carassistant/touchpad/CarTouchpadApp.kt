package com.carassistant.touchpad

import android.app.Application

class CarTouchpadApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppPreferences.applySavedTheme(this)
    }
}
