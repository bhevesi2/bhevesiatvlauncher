package hu.otthon.launcher

import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import hu.otthon.launcher.apps.AppEntry
import hu.otthon.launcher.apps.AppTile
import hu.otthon.launcher.apps.Apps
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.ColScroller
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.apps.FavStore
import hu.otthon.launcher.apps.FolderTile
import hu.otthon.launcher.apps.Folders
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.ui.HeadButton
import hu.otthon.launcher.ui.PanelActivity
import hu.otthon.launcher.ui.PanelFrame
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label

/**
 * Every installed app, on a page of its own: the favourites first, as on the home screen, then
 * the folders, then the rest by name; an app in a folder is shown only inside it. OK on a folder
 * opens it on the same page (Back returns to all the apps); Search narrows the list by name. Hold OK on an app: favourites, folders; on a folder: favourites, rename, delete.
 */
class AllAppsActivity : PanelActivity() {

    private lateinit var frame: PanelFrame
    private lateinit var list: LinearLayout
    private lateinit var scroll: ColScroller
    private lateinit var cfg: Config
    private lateinit var search: HeadButton
    private lateinit var more: HeadButton
    private val columns = 6
    private var apps: List<AppEntry> = emptyList()
    /** The folder shown, or null for all the apps. */
    private var openFolder: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = Config.load(this)
        frame = PanelFrame(this, "All apps", "Hold OK: favorites and folders")
        search = frame.head.search { askSearch() }
        more = frame.head.more { listOf("Arrange the folders" to { arrange() }) }

        // The side padding lives inside the scroller, so a zoomed tile at the edge is never cut.
        scroll = ColScroller(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipChildren = false
            clipToPadding = false
            setPadding(dp(22f), dp(16f), dp(22f), dp(22f))
        }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
        scroll.addView(list)
        frame.panel.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(frame.root)
        animateIn(frame.page)

        Bg.run({ Apps.all(this) }) { all -> if (all != null) afterEnter { apps = all; build() } }
    }

    override fun onResume() {
        super.onResume()
        cfg = Config.load(this)
        frame.update(cfg)
    }

    /** One cell of the grid: a tile and its name under it. */
    private class Item(val app: AppEntry?, val folder: Folders.Folder?)

    /** What the list is narrowed to, by name; empty: everything. */
    private var query = ""

    /** The page's parts, each with its heading: the favourites, the folders, the rest; an open folder or a search is one part. */
    private fun sections(folders: List<Folders.Folder>, folder: Folders.Folder?): List<Pair<String, List<Item>>> {
        fun app(pkg: String) = apps.firstOrNull { it.pkg == pkg }?.let { Item(it, null) }
        if (query.isNotEmpty()) {
            fun fits(s: String) = fold(s).contains(fold(query))
            return listOf("Results for “$query” · " to (folders.filter { fits(it.name) }.map { Item(null, it) } + apps.filter { fits(it.label) }.map { Item(it, null) }))
                .map { (name, items) -> name + items.size to items }
        }
        if (folder != null) return listOf("" to folder.apps.mapNotNull { app(it) })
        val favs = FavStore.get(this, cfg)
        val first = favs.mapNotNull { t -> if (Folders.isToken(t)) folders.firstOrNull { it.id == Folders.idOf(t) }?.let { Item(null, it) } else app(t) }
        val inFolders = folders.flatMap { it.apps }.toHashSet()
        val rest = apps.filter { it.pkg !in inFolders && it.pkg !in favs }.map { Item(it, null) }
        val other = folders.filter { Folders.token(it.id) !in favs }.map { Item(null, it) }
        return listOf("Favorites" to first, "Folders" to other, (if (first.isEmpty() && other.isEmpty()) "" else "Other apps") to rest).filter { it.second.isNotEmpty() }
    }

    /** Without accents and capitals: "fajl" finds "Fájlkezelő". */
    private fun fold(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }

    /** Builds the grid again; focus goes to [focusKey] (a package or a folder token) when it is there. */
    private fun build(focusKey: String? = null) {
        val folders = Folders.all(this)
        val folder = openFolder?.let { id -> folders.firstOrNull { it.id == id } }
        if (openFolder != null && folder == null) openFolder = null
        frame.titleView.text = Lang.tr(folder?.name ?: "All apps")
        search.on = query.isNotEmpty()
        more.visibility = if (folders.isEmpty()) View.GONE else View.VISIBLE
        list.removeAllViews()
        var focusTo: View? = null
        var first: View? = null
        for ((name, items) in sections(folders, folder)) {
            if (name.isNotEmpty()) list.addView(label(name, 15f, C.TEXT, bold = true), LinearLayout.LayoutParams(-2, -2).apply {
                topMargin = if (list.childCount > 0) dp(20f) else 0; bottomMargin = dp(12f)
            })
            items.chunked(columns).forEachIndexed { line, some ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
                for (k in 0 until columns) {
                    val lp = LinearLayout.LayoutParams(0, -2, 1f).apply { if (k > 0) leftMargin = dp(12f) }
                    val item = some.getOrNull(k)
                    if (item == null) { row.addView(View(this), lp.apply { height = 1 }); continue }
                    val tile = tile(item)
                    if (first == null) first = tile
                    if (focusKey != null && focusTo == null && keyOf(item) == focusKey) focusTo = tile
                    row.addView(cell(tile, item), lp)
                }
                list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { if (line > 0) topMargin = dp(12f) })
            }
        }
        if (first == null) list.addView(label(when {
            folder != null -> "This folder is empty. Hold OK on an app and choose Add to folder."
            query.isNotEmpty() -> "No app with this name"
            else -> "No apps"
        }, 13f, C.TEXT2))
        (focusTo ?: first ?: search).requestFocus()
    }

    private fun keyOf(item: Item) = item.folder?.let { Folders.token(it.id) } ?: item.app!!.pkg

    private fun tile(item: Item): View {
        val f = item.folder
        if (f != null) return FolderTile(this, f, f.apps.mapNotNull { p -> apps.firstOrNull { it.pkg == p } }).apply {
            setOnClickListener { openFolder(f.id) }
            setOnLongClickListener { folderMenu(f); true }
        }
        val app = item.app!!
        return AppTile(this, app).apply {
            setOnClickListener { if (!Apps.launch(this@AllAppsActivity, app.pkg)) toast("Can't open ${app.label}") }
            setOnLongClickListener { menu(app); true }
        }
    }

    /** The tile says its name itself; under it once more only when the favourites have theirs too (Settings › Favorites row). */
    private fun cell(tile: View, item: Item): View {
        val cell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
        cell.addView(tile, LinearLayout.LayoutParams(-1, dp(76f)))
        if (cfg.appNames && item.app?.banner != null) cell.addView(label(item.app.label, 12f, C.TEXT2).apply { maxLines = 2; setPadding(dp(2f), dp(6f), 0, 0) })
        return cell
    }

    private fun openFolder(id: String) {
        openFolder = id
        query = ""
        build()
        scroll.scrollTo(0, 0)
    }

    private fun askSearch() = Popup.text(this, "Search", query, "Name of the app") { v ->
        query = v
        openFolder = null
        build()
        scroll.scrollTo(0, 0)
    }

    /** The folders by name; one opens its own menu. */
    private fun arrange() {
        val folders = Folders.all(this)
        Popup.menu(this, Lang.tr("Arrange the folders"), folders.map { it.name }) { i -> folderMenu(folders[i]) }
    }

    // ---------- menus ----------

    private fun menu(app: AppEntry) {
        val favs = FavStore.get(this, cfg)
        val isFav = favs.contains(app.pkg)
        val inFolder = Folders.folderOf(Folders.all(this), app.pkg)
        val items = mutableListOf(if (isFav) "Remove from favorites" else "Add to favorites")
        items.add(if (inFolder == null) "Add to folder" else "Move to another folder")
        if (inFolder != null) items.add("Take out of the folder")
        items.add("Open")
        Popup.menu(this, app.label, items) { which ->
            when (items[which]) {
                "Remove from favorites", "Add to favorites" -> {
                    if (isFav) favs.remove(app.pkg) else favs.add(app.pkg)
                    FavStore.set(this, favs)
                    toast(if (isFav) "Removed from favorites" else "Added to favorites")
                    build(app.pkg)
                }
                "Add to folder", "Move to another folder" -> chooseFolder(app, inFolder?.id)
                "Take out of the folder" -> {
                    Folders.remove(this, app.pkg)
                    build(app.pkg)
                }
                else -> Apps.launch(this, app.pkg)
            }
        }
    }

    /** The folders to put [app] into, and a new one. */
    private fun chooseFolder(app: AppEntry, current: String?) {
        val folders = Folders.all(this).filter { it.id != current }
        val items = folders.map { it.name } + Lang.tr("New folder…")
        Popup.menu(this, app.label, items) { which ->
            if (which < folders.size) {
                Folders.add(this, folders[which].id, app.pkg)
                toast("Moved to ${folders[which].name}")
                build(if (openFolder != null) null else Folders.token(folders[which].id))
            } else {
                val suggested = Folders.nextName(Folders.all(this), Lang.tr("Folder"))
                Popup.text(this, "New folder", suggested, "Name of the folder") { name ->
                    val id = Folders.create(this, name.ifBlank { suggested }, app.pkg)
                    build(if (openFolder != null) null else Folders.token(id))
                }
            }
        }
    }

    private fun folderMenu(f: Folders.Folder) {
        val token = Folders.token(f.id)
        val favs = FavStore.get(this, cfg)
        val isFav = favs.contains(token)
        val items = listOf("Open", if (isFav) "Remove from favorites" else "Add to favorites", "Rename", "Delete folder")
        Popup.menu(this, f.name, items) { which ->
            when (which) {
                0 -> openFolder(f.id)
                1 -> {
                    if (isFav) favs.remove(token) else favs.add(token)
                    FavStore.set(this, favs)
                    toast(if (isFav) "Removed from favorites" else "Added to favorites")
                    build(token)
                }
                2 -> Popup.text(this, "Rename", f.name, "Name of the folder") { name ->
                    Folders.rename(this, f.id, name)
                    build(token)
                }
                3 -> Popup.menu(this, Lang.tr("Delete \"${f.name}\"? The apps stay."), listOf("Delete folder", "Cancel")) { yes ->
                    if (yes == 0) {
                        Folders.delete(this, f.id)
                        build(f.apps.firstOrNull())
                    }
                }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_SEARCH) { askSearch(); return true }
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            (currentFocus as? AppTile)?.let { menu(it.app); return true }
            (currentFocus as? FolderTile)?.let { folderMenu(it.folder); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // inside a folder, Back returns to all the apps (to the folder's tile)
        if (query.isNotEmpty()) { query = ""; build(); return }
        val f = openFolder
        if (f != null) {
            openFolder = null
            build(Folders.token(f))
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    private fun toast(msg: String) = Toast.makeText(this, Lang.tr(msg), Toast.LENGTH_SHORT).show()
}
