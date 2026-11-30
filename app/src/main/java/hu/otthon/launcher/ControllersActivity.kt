package hu.otthon.launcher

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

/**
 * The game controllers: which are connected, how full their batteries are (where the TV can
 * tell), how to pair a new one, and a test: every button pressed and both sticks shown live, so
 * it is plain whether a controller works before a game is started. The controller's own buttons
 * only show in the test; the remote's Back leaves.
 */
class ControllersActivity : PanelActivity(), InputManager.InputDeviceListener {
    private lateinit var backdrop: Backdrop
    private lateinit var list: LinearLayout
    private lateinit var pressed: TextView
    private lateinit var sticks: Sticks
    private lateinit var inputs: InputManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        inputs = getSystemService(Context.INPUT_SERVICE) as InputManager
        val root = FrameLayout(this)
        backdrop = Backdrop(this)
        root.addView(backdrop, FrameLayout.LayoutParams(-1, -1))
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Look.panel(this@ControllersActivity)
            setPadding(dp(26f), dp(20f), dp(26f), dp(20f))
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(IconView(this, 20f).apply { icon = "mdi:controller"; setTextColor(C.TEXT) },
            LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(10f) })
        head.addView(label("Controllers", 18f, C.TEXT, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(label("The remote's Back: leave", 10.5f, C.TEXT3))
        panel.addView(head)

        val cols = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        FocusGlide.install(left)
        left.addView(list)
        val pair = RowView(this, "Pair a new controller", null)
        pair.forward()
        pair.setOnClickListener { pairNew() }
        left.addView(pair, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10f) })
        for ((i, line) in listOf(
            "Xbox: hold the small pairing button on top until the logo flashes fast.",
            "PlayStation: hold Share (Create) and the PS button until the light flashes.",
            "Then choose it on the TV's list of accessories."
        ).withIndex()) left.addView(label(line, 11f, C.TEXT3).apply { setPadding(dp(4f), dp(if (i == 0) 12f else 4f), dp(4f), 0) })
        cols.addView(left, LinearLayout.LayoutParams(0, -1, 1f))

        // the test: the last buttons pressed and both sticks
        val test = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = rounded(C.ROW, dp(Look.R_PANEL).toFloat())
            setPadding(dp(18f), dp(16f), dp(18f), dp(16f))
        }
        test.addView(label("Test", 13f, C.TEXT, bold = true))
        test.addView(label("Press any button or move a stick on the controller", 11f, C.TEXT3).apply { setPadding(0, dp(4f), 0, dp(10f)) })
        sticks = Sticks(this)
        test.addView(sticks, LinearLayout.LayoutParams(dp(260f), dp(120f)))
        pressed = label("–", 16f, C.TEXT, bold = true).apply { gravity = Gravity.CENTER; setPadding(0, dp(12f), 0, 0) }
        test.addView(pressed, LinearLayout.LayoutParams(-1, -2))
        cols.addView(test, LinearLayout.LayoutParams(dp(320f), -2).apply { leftMargin = dp(24f) })
        panel.addView(cols, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(16f) })

        root.addView(panel, FrameLayout.LayoutParams(-1, -1).apply {
            leftMargin = dp(30f); rightMargin = dp(30f); topMargin = dp(24f); bottomMargin = dp(24f)
        })
        setContentView(root)
        animateIn(panel)
        val app = applicationContext
        Bg.slow({ Mdi.warm(app); true }) { fill() }
    }

    override fun onStart() {
        super.onStart()
        val cfg = Config.load(this)
        backdrop.setDim(cfg.dim)
        backdrop.show(cfg.background, Backgrounds.phase(this, cfg), false)
        inputs.registerInputDeviceListener(this, Bg.main)
        fill()
    }

    override fun onStop() {
        inputs.unregisterInputDeviceListener(this)
        super.onStop()
    }

    override fun onInputDeviceAdded(deviceId: Int) = fill()
    override fun onInputDeviceRemoved(deviceId: Int) = fill()
    override fun onInputDeviceChanged(deviceId: Int) = fill()

    private fun fill() {
        if (!::list.isInitialized) return
        val focusedAt = list.indexOfChild(currentFocus)
        list.removeAllViews()
        val pads = Controllers.connected()
        if (pads.isEmpty()) {
            list.addView(label("No controller connected", 12f, C.TEXT2).apply { setPadding(dp(4f), dp(8f), dp(4f), dp(4f)) })
        }
        for (d in pads) {
            val battery = Controllers.battery(this, d)
            val r = RowView(this, d.name, battery?.let { "🔋 $it%" } ?: Lang.tr("Connected"))
            r.setOnClickListener { toast(Lang.tr("Press its buttons: they show on the right")) }
            list.addView(r, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4f) })
        }
        if (focusedAt >= 0) list.getChildAt(focusedAt.coerceAtMost(list.childCount - 1))?.requestFocus()
    }

    private fun pairNew() {
        // the TV's own "add accessory" screen, else Bluetooth's settings
        val tries = listOf(Intent("com.google.android.intent.action.CONNECT_INPUT"), Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
        for (i in tries) {
            try {
                startActivity(i)
                return
            } catch (e: Exception) { }
        }
        toast("The TV's pairing screen could not be opened: Settings › Remotes & accessories")
    }

    // ---------- the test ----------

    private fun isPad(e: android.view.InputEvent): Boolean {
        val s = e.source
        return (s and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD || (s and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // a controller's buttons are shown, not used: its B must not leave, its A not press a row
        if (isPad(event) && (KeyEvent.isGamepadButton(event.keyCode) || event.device?.let { Controllers.isPad(it) } == true)) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                pressed.text = Controllers.buttonName(event.keyCode) + "  ·  " + (event.device?.name ?: "")
                pressed.animate().cancel()
                pressed.alpha = 1f
                pressed.scaleX = 1.15f
                pressed.scaleY = 1.15f
                pressed.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (isPad(event) && event.action == MotionEvent.ACTION_MOVE) {
            sticks.set(
                event.getAxisValue(MotionEvent.AXIS_X), event.getAxisValue(MotionEvent.AXIS_Y),
                event.getAxisValue(MotionEvent.AXIS_Z), event.getAxisValue(MotionEvent.AXIS_RZ),
                maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE)),
                maxOf(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS))
            )
            val hx = event.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hy = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
            if (hx != 0f || hy != 0f) pressed.text = when {
                hx < 0 -> "◀"
                hx > 0 -> "▶"
                hy < 0 -> "▲"
                else -> "▼"
            } + "  ·  " + (event.device?.name ?: "")
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    private fun toast(msg: String) = android.widget.Toast.makeText(this, Lang.tr(msg), android.widget.Toast.LENGTH_SHORT).show()

    /** Both sticks as dots in circles, and the triggers as two bars between them. */
    private class Sticks(ctx: Context) : View(ctx) {
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0x59FFFFFF; strokeWidth = ctx.dp(1.5f).toFloat() }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFAC775.toInt() }
        private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFFFFF }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFAC775.toInt() }
        private var v = FloatArray(6)

        fun set(lx: Float, ly: Float, rx: Float, ry: Float, lt: Float, rt: Float) {
            v = floatArrayOf(lx, ly, rx, ry, lt, rt)
            invalidate()
        }

        override fun onDraw(c: Canvas) {
            val h = height.toFloat()
            val r = h / 2f - 4f
            fun stick(cx: Float, x: Float, y: Float) {
                c.drawCircle(cx, h / 2f, r, ring)
                c.drawCircle(cx + x * (r - 8f), h / 2f + y * (r - 8f), 10f, dot)
            }
            stick(r + 4f, v[0], v[1])
            stick(width - r - 4f, v[2], v[3])
            val bw = 10f
            val mid = width / 2f
            for ((i, t) in listOf(v[4], v[5]).withIndex()) {
                val x = mid - 14f + i * 22f
                c.drawRoundRect(x, 8f, x + bw, h - 8f, 5f, 5f, bar)
                val top = h - 8f - (h - 16f) * t.coerceIn(0f, 1f)
                c.drawRoundRect(x, top, x + bw, h - 8f, 5f, 5f, fill)
            }
        }
    }
}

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
