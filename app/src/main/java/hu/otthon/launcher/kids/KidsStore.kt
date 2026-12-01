package hu.otthon.launcher.kids

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.base.Schema

/** Writes the kids profile part of config.json. */
object KidsStore {
    fun edit(ctx: Context, block: (JSONObject) -> Unit) = ConfigStore.edit(ctx) { r -> block(ConfigStore.obj(r, Schema.KIDS)) }

    fun setApps(ctx: Context, apps: List<String>) = edit(ctx) { k -> k.put(Schema.Kids.APPS, JSONArray().apply { apps.forEach { put(it) } }) }
}
