package hu.otthon.launcher.home

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import hu.otthon.launcher.apps.AppTile
import hu.otthon.launcher.apps.Apps
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.base.FavStore
import hu.otthon.launcher.apps.FolderCallout
import hu.otthon.launcher.apps.FolderTile
import hu.otthon.launcher.apps.Folders
import hu.otthon.launcher.HomeActivity
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.apps.MoveArrows
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label

/** The favourites row's editing: its menu, carrying a tile, the folders opened on it. */
class FavoritesRow(h: HomeActivity) : HomePart(h) {
    internal var folderOpen: View? = null

    /** The favourite being moved (Hold OK › Move), as on Google TV home: ◀ ▶ moves it, OK puts it down. */
    internal var moving: View? = null

    fun favMenu(tile: View) {
        with(h) {
            val token = tile.tag as? String ?: return
            val folder = (tile as? FolderTile)?.folder
            val title = folder?.name ?: Apps.one(this, token)?.label ?: token
            val items = if (folder != null) listOf("Move", "Rename", "Remove from favorites")
                else listOf("Move", "Remove from favorites")
            Popup.menu(this, title, items) { which ->
                when (items[which]) {
                    "Open" -> tile.performClick()
                    "Move" -> startMove(tile)
                    "Rename" -> Popup.text(this, "Rename", folder!!.name, "Name of the folder") { name ->
                        Folders.rename(this, folder.id, name)
                        signature = ""
                        reload(favRow.indexOfChild(tile).coerceAtLeast(0))
                    }
                    "Remove from favorites" -> {
                        val favs = FavStore.get(this, cfg)
                        val at = favRow.indexOfChild(tile)
                        favs.remove(token)
                        FavStore.set(this, favs)
                        signature = ""
                        reload((at - 1).coerceAtLeast(0))
                    }
                }
            }
    }
    }

    internal val moveArrows by lazy { MoveArrows(h.dp(10f).toFloat()) }

    fun startMove(tile: View) {
        with(h) {
            if (favRow.childCount < 2) return
            moving = tile
            tile.requestFocus()
            tile.foreground = moveArrows
            tile.animate().translationY(-dp(6f).toFloat()).setDuration(150).start()
            toast("◀ ▶ to move, OK when done")
    }
    }

    /** One step to the left or the right: the neighbour slides over to the other side. */
    fun shift(dir: Int) {
        with(h) {
            val tile = moving ?: return
            val i = favRow.indexOfChild(tile)
            val j = i + dir
            if (i < 0 || j < 0 || j >= favRow.childCount) return
            val other = favRow.getChildAt(j)
            if (other.tag !is String) return
            // the tile that has the focus stays where it is in the hierarchy; the neighbour moves
            favRow.removeViewAt(j)
            favRow.addView(other, i)
            for (k in 0 until favRow.childCount) {
                val lp = favRow.getChildAt(k).layoutParams as LinearLayout.LayoutParams
                lp.leftMargin = if (k == 0) 0 else dp(12f)
            }
            favRow.requestLayout()
            h.topBar.syncNames()
            val step = (tile.width + dp(12f)).toFloat()
            if (Motion.level != Motion.OFF) {
                other.translationX = dir * step
                other.animate().translationX(0f).setDuration(180).setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
                tile.translationX = -dir * step
                tile.animate().translationX(0f).setDuration(180).setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
            }
            tile.post { tile.requestRectangleOnScreen(android.graphics.Rect(0, 0, tile.width, tile.height)) }
    }
    }

    /** OK or Back: the favourite is put down and the new order kept. */
    fun endMove() {
        with(h) {
            val tile = moving ?: return
            moving = null
            tile.foreground = null
            tile.animate().translationY(0f).setDuration(150).start()
            val shown = (0 until favRow.childCount).mapNotNull { favRow.getChildAt(it).tag as? String }
            // what is not on the row (an app not installed now) keeps its place at the end
            val rest = FavStore.get(this, cfg).filter { it !in shown }
            FavStore.set(this, shown + rest)
    }
    }

    fun openFolder(tile: FolderTile) {
        with(h) {
            if (folderOpen === tile) { closeFolder(true); return }
            val f = Folders.get(this, tile.folder.id) ?: return
            val apps = Folders.apps(this, f)
            folderRow.removeAllViews()
            folderTitle.text = f.name
            val tileW = favRow.getChildAt(0)?.width?.takeIf { it > 0 } ?: dp(140f)
            apps.forEachIndexed { i, app ->
                val t = AppTile(this, app)
                t.setOnClickListener { if (!Apps.launch(this, app.pkg)) toast("Can't open ${app.label}") }
                t.setOnLongClickListener {
                    Popup.menu(this, app.label, listOf("Open", "Take out of the folder")) { which ->
                        if (which == 0) Apps.launch(this, app.pkg) else {
                            Folders.remove(this, app.pkg)
                            signature = ""
                            reload(favRow.indexOfChild(tile).coerceAtLeast(0))
                        }
                    }
                    true
                }
                folderRow.addView(t, LinearLayout.LayoutParams(tileW, dp(76f)).apply { if (i > 0) leftMargin = dp(12f) })
            }
            if (apps.isEmpty()) {
                folderRow.addView(label("Empty folder: add apps on the All apps screen (Hold OK on an app)", 11f, C.TEXT2),
                    LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_VERTICAL })
            }
            folderOpen = tile
            folderBox.visibility = View.VISIBLE
            folderBox.post { placeCallout() }
            if (Motion.level != Motion.OFF) {
                folderBox.alpha = 0f
                folderBox.translationY = dp(12f).toFloat()
                folderBox.animate().alpha(1f).translationY(0f).setDuration(200)
                    .setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
            }
            folderRow.getChildAt(0)?.takeIf { it.isFocusable }?.requestFocus()
    }
    }

    internal val folderCallout by lazy { FolderCallout(0f, h.dp(9f).toFloat(), h.dp(5f).toFloat()) }

    /** A band across the whole screen, its point over the folder's tile. */
    fun placeCallout() {
        with(h) {
            val tile = folderOpen ?: return
            val c = folderCallout
            c.left = 0f
            c.right = folderBox.width.toFloat()
            val at = IntArray(2)
            val box = IntArray(2)
            tile.getLocationInWindow(at)
            folderBox.getLocationInWindow(box)
            c.tipX = (at[0] - box[0]) + tile.width / 2f
            folderBox.invalidate()
    }
    }

    /** The folder's row goes; with [refocus] the folder's own tile gets the focus back. */
    fun closeFolder(refocus: Boolean) {
        with(h) {
            val tile = folderOpen ?: return
            folderOpen = null
            folderBox.animate().cancel()
            folderBox.visibility = View.GONE
            folderRow.removeAllViews()
            if (refocus && tile.parent === favRow) tile.requestFocus()
    }
    }
}
