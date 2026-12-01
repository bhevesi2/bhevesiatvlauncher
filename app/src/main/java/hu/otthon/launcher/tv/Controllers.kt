package hu.otthon.launcher.tv

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.hardware.input.InputManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** The game controllers connected to the TV. */
object Controllers {
    fun isPad(d: InputDevice): Boolean {
        if (d.isVirtual) return false
        val s = d.sources
        return (s and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD || (s and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
    }

    /** One entry per controller (a controller can show up as several input devices). */
    fun connected(): List<InputDevice> = InputDevice.getDeviceIds().toList()
        .mapNotNull { InputDevice.getDevice(it) }
        .filter { isPad(it) }
        .distinctBy { it.descriptor }

    /**
     * The battery in percent, where the TV can tell: from the controller itself on Android 12
     * and later, else from Bluetooth (by the controller's name). null when it can't.
     */
    fun battery(ctx: Context, d: InputDevice): Int? {
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                val b = d.batteryState
                if (b.isPresent && !b.capacity.isNaN()) return Math.round(b.capacity * 100)
            } catch (e: Exception) { }
        }
        return try {
            @Suppress("DEPRECATION")
            val adapter = android.bluetooth.BluetoothAdapter.getDefaultAdapter() ?: return null
            val dev = adapter.bondedDevices.firstOrNull { it.name == d.name } ?: return null
            val level = dev.javaClass.getMethod("getBatteryLevel").invoke(dev) as Int
            if (level in 0..100) level else null
        } catch (e: Throwable) { null }
    }

    fun buttonName(code: Int): String = when (code) {
        KeyEvent.KEYCODE_BUTTON_A -> "A"
        KeyEvent.KEYCODE_BUTTON_B -> "B"
        KeyEvent.KEYCODE_BUTTON_X -> "X"
        KeyEvent.KEYCODE_BUTTON_Y -> "Y"
        KeyEvent.KEYCODE_BUTTON_L1 -> "LB / L1"
        KeyEvent.KEYCODE_BUTTON_R1 -> "RB / R1"
        KeyEvent.KEYCODE_BUTTON_L2 -> "LT / L2"
        KeyEvent.KEYCODE_BUTTON_R2 -> "RT / R2"
        KeyEvent.KEYCODE_BUTTON_THUMBL -> "L3"
        KeyEvent.KEYCODE_BUTTON_THUMBR -> "R3"
        KeyEvent.KEYCODE_BUTTON_START -> "Start / Menu"
        KeyEvent.KEYCODE_BUTTON_SELECT -> "Select / View"
        KeyEvent.KEYCODE_BUTTON_MODE -> "Xbox / PS"
        KeyEvent.KEYCODE_DPAD_UP -> "▲"
        KeyEvent.KEYCODE_DPAD_DOWN -> "▼"
        KeyEvent.KEYCODE_DPAD_LEFT -> "◀"
        KeyEvent.KEYCODE_DPAD_RIGHT -> "▶"
        KeyEvent.KEYCODE_BACK -> "B (Back)"
        else -> KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_").replace('_', ' ')
    }
}
