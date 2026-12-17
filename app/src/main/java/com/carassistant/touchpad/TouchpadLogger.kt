package com.carassistant.touchpad

import android.os.Handler
import android.os.Looper
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

object TouchpadLogger {
    private const val TAG = "CarTouchpad"
    private const val MAX_LINES = 200

    private val mainHandler = Handler(Looper.getMainLooper())
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val reusableDate = Date()
    private val lines = ArrayDeque<String>(MAX_LINES)
    private val listeners = CopyOnWriteArrayList<(String) -> Unit>()

    @Synchronized
    fun log(message: String) {
        reusableDate.time = System.currentTimeMillis()
        val ts = timeFormat.format(reusableDate)
        val line = "[$ts] $message"
        Log.i(TAG, message)
        if (lines.size >= MAX_LINES) {
            lines.removeFirst()
        }
        lines.addLast(line)
        if (listeners.isNotEmpty()) {
            notifyListeners(lines.joinToString("\n"))
        }
    }

    @Synchronized
    fun error(message: String, throwable: Throwable? = null) {
        reusableDate.time = System.currentTimeMillis()
        val ts = timeFormat.format(reusableDate)
        val suffix = if (throwable != null) " (${throwable.javaClass.simpleName}: ${throwable.message})" else ""
        val line = "[$ts] [ERR] $message$suffix"
        Log.e(TAG, message, throwable)
        if (lines.size >= MAX_LINES) {
            lines.removeFirst()
        }
        lines.addLast(line)
        if (listeners.isNotEmpty()) {
            notifyListeners(lines.joinToString("\n"))
        }
    }

    @Synchronized
    fun getSnapshot(): String = lines.joinToString("\n")

    @Synchronized
    fun clear() {
        lines.clear()
        if (listeners.isNotEmpty()) {
            notifyListeners("")
        }
    }

    fun addListener(listener: (String) -> Unit) {
        listeners.add(listener)
        val snapshot = getSnapshot()
        mainHandler.post { listener(snapshot) }
    }

    fun removeListener(listener: (String) -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyListeners(snapshot: String) {
        mainHandler.post {
            for (listener in listeners) {
                listener(snapshot)
            }
        }
    }
}
