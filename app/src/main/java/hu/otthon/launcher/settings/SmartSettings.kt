package hu.otthon.launcher.settings

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import hu.otthon.launcher.tv.Adb
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.base.Lang
import hu.otthon.launcher.lovelace.Lovelace
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.PopupService
import hu.otthon.launcher.base.PopupTrigger
import hu.otthon.launcher.base.Schema
import hu.otthon.launcher.ui.SegmentRow
import hu.otthon.launcher.SettingsActivity

/** Smart home: the Home Assistant connection, dashboard, Today panel, notifications, cameras, quick settings lights. */
class SmartSettings(ui: SettingsActivity) : SettingsPart(ui) {
    override fun root() = smartRoot()

    override fun sub(key: String): Pair<String, () -> Unit>? = when (key) {
        "ha" -> "Connection" to { haPage() }
        "dashboard" -> "Dashboard" to { dashboardPage() }
        "today" -> "Today panel" to { todayPage() }
        "notify" -> "Notifications" to { notifyPage() }
        "cameras" -> "Cameras" to { camerasPage() }
        "qlights" -> "Quick settings lights" to { quickLightsPage() }
        else -> null
    }

    /** The kids profile's time helpers are looked up in Home Assistant once, when its page is first shown. */
    private var boardsAsked = false

    private var boardsFailed = false

    fun camerasPage() {
        with(ui) {
            section("Camera wall")
            entityList("cameras", { r -> ConfigStore.array(r, Schema.CAMERAS) }, cfg.cameras, "Add camera", "camera", false)
            note("Every camera listed here is on the camera wall, in this order.")
            toggle("Live video instead of pictures", cfg.liveVideo) { on ->
                edit { r -> Schema.liveVideo.put(r, on) }
            }
            note("Full screen and the pop-ups play the cameras' video from Frigate's RTSP restream; the camera wall stays pictures. If a stream does not start within ten seconds, pictures are shown as before.")
            if (cfg.liveVideo) advanced("live") {
                row("Stream address", cfg.liveUrl) {
                    Popup.text(this, "Stream address", cfg.liveUrl, "{host}: Home Assistant's address, {camera}: the camera's name") { v ->
                        edit { r -> Schema.liveUrl.put(r, v.ifBlank { Schema.DEFAULT_LIVE_URL }) }
                    }
                }
                note("Frigate's add-on only offers the restream when its port 8554 is open.")
                cfg.cameras.firstOrNull()?.let { cam -> row("Example", cfg.stream(cam.entity) ?: "") }
            }

            section("Pop-ups")
            toggle("Show cameras over other apps", cfg.popups) { on ->
                edit { r -> Schema.popups.put(r, on) }
                PopupService.sync(this)
            }
            note("When one of the sensors below turns on, its camera appears in the bottom right corner for a while, over whatever is on. While it is up, Back closes it, OK opens the camera full screen and any other key just closes it.")
            if (!cfg.popups) return
            if (!PopupService.allowed(this)) {
                row("Allow pop-ups over other apps", "needs Home Assistant") {
                    Adb.run(this, cfg, PopupService.allowCommand(this)) { r ->
                        Bg.main.postDelayed({
                            toast(if (r == Adb.Result.OK && PopupService.allowed(this)) "Pop-ups allowed" else Adb.explain(r))
                            change { }
                        }, 600)
                    }
                }
            }
            val lengths = listOf(10, 20, 30, 60)
            add(SegmentRow(this, "Show for", lengths.map { "$it s" }, lengths.indexOf(cfg.popupSeconds).let { if (it < 0) 1 else it }) { i ->
                ConfigStore.edit(this) { r -> Schema.popupSeconds.put(r, lengths[i]) }
                cfg = Config.load(this)
                PopupService.sync(this)
            })
            val triggers = cfg.popupTriggers
            // the first edit writes the automatic list into the settings file, so it can be changed
            fun list(r: JSONObject): JSONArray {
                val o = ConfigStore.obj(r, Schema.POPUPS)
                if (!o.has(Schema.TRIGGERS)) {
                    val a = JSONArray()
                    triggers.forEach { a.put(JSONObject().put("entity", it.entity).put("camera", it.camera)) }
                    o.put(Schema.TRIGGERS, a)
                }
                return o.getJSONArray(Schema.TRIGGERS)
            }
            section("Pop up when")
            if (triggers.isEmpty()) row("No sensors yet")
            orderList("pop", triggers.size, { triggers[it].title }, { i -> cfg.cameras.firstOrNull { it.entity == triggers[i].camera }?.title ?: triggers[i].camera },
                desc = { triggers[it].entity + "  →  " + triggers[it].camera }) { i ->
                val t = triggers[i]
                listOf(
                    "Choose the camera" to {
                        pick("Camera to show", "camera") { entity, _ ->
                            edit { r -> list(r).getJSONObject(i).put("camera", entity) }
                            PopupService.sync(this)
                        }
                    },
                    "Show it now" to { PopupService.test(this, t.camera) },
                    "Remove" to {
                        edit { r -> list(r).remove(i) }
                        PopupService.sync(this)
                    }
                )
            }
            row("+  Add sensor", "for example a person on a camera") {
                pick("Sensor that opens the pop-up", "binary_sensor") { entity, _ ->
                    edit { r -> list(r).put(JSONObject().put("entity", entity).put("camera", PopupTrigger.cameraFor(entity))) }
                    PopupService.sync(this)
                }
            }
    }
    }

    fun smartRoot() {
        with(ui) {
            val line = summary(when {
                !cfg.haOn -> "Home Assistant is switched off"
                !cfg.haEnabled -> "Home Assistant is not set up yet"
                else -> "Home Assistant: checking…"
            })
            cfg.client()?.let { client ->
                Bg.run({ client.ping() }) { v ->
                    line.text = Lang.tr(if (v != null) "Home Assistant: connected" else "Home Assistant: not reachable") + (v?.let { "  ·  $it" } ?: "")
                }
            }
            go("ha", "Connection", if (!cfg.haOn) "Off" else cfg.haUrl ?: "Not set")
            note("The server's address and the access token; Home Assistant can also be switched off here.")
            if (!cfg.haOn) return
            go("dashboard", "Dashboard", Lovelace.chosenTitle(this))
            note("What opens from the status bar or the dashboard button: one of Home Assistant's dashboards or the built-in one, and the weather.")
            go("cameras", "Cameras", if (cfg.cameras.size == 1) "1 item" else "${cfg.cameras.size} items")
            note("The camera wall, live video and the camera pop-ups over other apps.")
            go("today", "Today panel", if (cfg.todoLists.size == 1) "1 item" else "${cfg.todoLists.size} items")
            note("The to-do lists on the Today panel.")
            go("notify", "Notifications", if (cfg.notify) "On" else "Off")
            note("Short messages from Home Assistant as a card over whatever is on.")
            go("qlights", "Quick settings lights", if (cfg.quickLights.isEmpty()) "Automatic" else if (cfg.quickLights.size == 1) "1 item" else "${cfg.quickLights.size} items")
            note("The lights on the quick settings' Home tiles. With none chosen, the light groups of the TV's room.")
    }
    }

    fun notifyPage() {
        with(ui) {
            toggle("Show Home Assistant notifications", cfg.notify) { on ->
                edit { r -> Schema.notify.put(r, on) }
                PopupService.sync(this)
            }
            note("Short messages from Home Assistant's \"TV notification\" script appear as a card in the top right corner for a few seconds, over whatever is on. The card takes no keys: the remote keeps working in the app.")
            if (!cfg.notify) return
            if (!PopupService.allowed(this)) {
                row("Allow cards over other apps", "needs Home Assistant") {
                    Adb.run(this, cfg, PopupService.allowCommand(this)) { r ->
                        Bg.main.postDelayed({
                            toast(if (r == Adb.Result.OK && PopupService.allowed(this)) "Allowed" else Adb.explain(r))
                            change { }
                        }, 600)
                    }
                }
            }
            val lengths = listOf(8, 12, 20, 30)
            add(SegmentRow(this, "Show for", lengths.map { "$it s" }, lengths.indexOf(cfg.notifySeconds).let { if (it < 0) 1 else it }) { i ->
                ConfigStore.edit(this) { r -> Schema.notifySeconds.put(r, lengths[i]) }
                cfg = Config.load(this)
                PopupService.sync(this)
            })
            row("Show a test notification") { PopupService.testNote(this) }
            advanced("notify") {
                row("Text helper", cfg.notifyEntity) {
                    pick("Helper the notifications are written to", "input_text") { entity, _ ->
                        edit { r -> Schema.notifyEntity.put(r, entity) }
                        PopupService.sync(this)
                    }
                }
                note("The input_text helper the script writes the message into.")
            }
    }
    }

    fun todayPage() {
        with(ui) {
            section("To-do lists")
            entityList("todo", { r ->
                if (!r.has(Schema.TODO_LISTS)) r.put(Schema.TODO_LISTS, JSONArray().put(JSONObject().put("entity", "todo.shopping_list").put("label", "")))
                ConfigStore.array(r, Schema.TODO_LISTS)
            }, cfg.todoLists, "Add to-do list", "todo", false)
            note("Shown on the Today panel, opened with the Today button.")
    }
    }

    fun quickLightsPage() {
        with(ui) {
            section("Lights")
            entityList("qlights", { r -> ConfigStore.array(r, Schema.QUICK_LIGHTS) }, cfg.quickLights, "Add a light", "light", false)
            note("The Home tiles of the quick settings: the cameras, all the lights of the TV's room, and these lights. With none chosen, the light groups of the TV's room are shown (at most four).")
    }
    }

    fun dashSections(r: JSONObject): JSONArray = with(ui) {
        ConfigStore.array(ConfigStore.obj(r, Schema.DASHBOARD), Schema.SECTIONS)
    }

    fun dashboardPage() {
        with(ui) {
            val chosen = Lovelace.chosen(this)
            if (!boardsAsked && cfg.haEnabled) {
                // the list as Home Assistant has it now; the one kept from last time shows meanwhile
                boardsAsked = true
                val c = cfg
                Bg.run({ Lovelace.fetchBoards(applicationContext, c) }) { got -> if (got == null) boardsFailed = true; change { } }
            }
            val r = row("Shown on this TV", Lovelace.chosenTitle(this)) {
                val boards = Lovelace.cachedBoards(this)
                val options = listOf("Built-in" to null) + boards.map { it.title to null }
                val paths = listOf(Lovelace.BUILT_IN) + boards.map { it.path }
                if (boards.isEmpty()) toast(if (boardsFailed) "Home Assistant's dashboards could not be read" else "Asking Home Assistant…")
                choose("Dashboard", options, paths.indexOf(chosen)) { i ->
                    Lovelace.choose(this, paths[i])
                }
            }
            r.forward()
            note("A Home Assistant dashboard is drawn by the launcher itself, with its switches, sliders and pop-ups: OK runs a card's tap action, Hold OK its hold action or the details. Each TV chooses on its own. Maps, web pages and some custom cards are left out on the TV.")
            section("Weather")
            row("Weather source", cfg.weather ?: "None") {
                pick("Choose weather source", "weather") { entity, _ ->
                    edit { r -> Schema.weather.put(r, entity) }
                }
            }
            note("Used by the weather in the status bar and on the built-in dashboard.")
            if (cfg.weather != null) row("Remove the weather") { edit { r -> Schema.weather.clear(r) } }
            section(if (chosen == Lovelace.BUILT_IN) "Built-in dashboard  ·  sections" else "Built-in dashboard  ·  not shown now")
            orderList("dash", cfg.sections.size, { cfg.sections[it].title }, { i ->
                val s = cfg.sections[i]
                val count = if (s.items.size == 1) "1 item" else "${s.items.size} items"
                if (s.hideWhen != null) "$count  ·  can hide" else count
            }, commit = { from, to -> edit { r -> moveIn(dashSections(r), from, to) } }) { i ->
                listOf("Open" to { open(sectionPage(i)) })
            }
            note("OK on a section: open it to change its items, or move it.")
            row("+  Add section") {
                Popup.text(this, "Section name", "") { v ->
                    if (v.isNotBlank()) edit { r -> dashSections(r).put(JSONObject().put("title", v).put("items", JSONArray())) }
                }
            }
    }
    }

    internal fun sectionPage(i: Int): SettingsActivity.Page = with(ui) {
        SettingsActivity.Page("Dashboard section") {
            val s = cfg.sections.getOrNull(i)
            if (s == null) {
                inlineNote("This section no longer exists.")
            } else {
                section("Section")
                row("Name", s.title) {
                    Popup.text(this, "Section name", s.title) { v -> if (v.isNotBlank()) edit { r -> dashSections(r).getJSONObject(i).put("title", v) } }
                }
                row("Hide while this is on", s.hideWhen ?: "Never hidden") {
                    pick("Hide while this is on", "input_boolean,binary_sensor,switch") { entity, _ ->
                        edit { r -> dashSections(r).getJSONObject(i).put("hide_when", entity) }
                    }
                }
                if (s.hideWhen != null) row("Never hide") { edit { r -> dashSections(r).getJSONObject(i).remove("hide_when") } }
                section("Items")
                entityList("sec", { r -> ConfigStore.array(dashSections(r).getJSONObject(i), "items") }, s.items, "Add item", "", true)
                section("More")
                expand("delete", "Delete section", null) {
                    row("Yes, delete “${s.title}”") {
                        openKey = null
                        ConfigStore.edit(this) { r -> dashSections(r).remove(i) }
                        onBackPressed()
                    }
                }
            }
        }
    }

    fun haPage() {
        with(ui) {
            toggle("Use Home Assistant", cfg.haOn) { on ->
                edit { Schema.haOn.put(it, on) }
                PopupService.sync(this)
            }
            note("Switched off: the launcher works on its own, without the dashboard, cameras, Today panel, quick actions, statuses, the Now playing card, pop-ups and the colour buttons. Everything set up for them is kept.")
            if (!cfg.haOn) return
            section("Connection")
            row("Server address", cfg.haUrl ?: "Not set") {
                Popup.text(this, "Server address", cfg.haUrl ?: "http://", "http://192.168.1.10:8123") { v -> edit { Schema.haUrl.put(it, v) } }
            }
            note("For example http://192.168.1.10:8123")
            val token = cfg.haToken
            row("Access token", if (token == null) "Not set" else "Saved  ·  ends in " + token.takeLast(4)) {
                Popup.text(this, "Long-lived access token", "", "Paste or type the token") { v ->
                    if (v.isNotBlank()) edit { Schema.haToken.put(it, v) }
                }
            }
            note("Tokens are created in Home Assistant under your profile › Security › Long-lived access tokens. It is kept sealed on this TV.")
            val status = row("Status", if (cfg.haEnabled) "Checking…" else "Not set up")
            cfg.client()?.let { client ->
                Bg.run({ client.ping() }) { v ->
                    status.valueView.text = if (v != null) "Connected  ·  Home Assistant $v" else "Not reachable"
                }
            }
            section("Sunrise and sunset")
            row("Location", String.format(Locale.US, "%.2f, %.2f", cfg.lat, cfg.lon))
            val client = cfg.client()
            if (client != null) row("Use Home Assistant's location") {
                Bg.run({ client.config() }) { c ->
                    val lat = c?.optDouble("latitude", Double.NaN) ?: Double.NaN
                    val lon = c?.optDouble("longitude", Double.NaN) ?: Double.NaN
                    if (lat.isNaN() || lon.isNaN()) toast("Home Assistant did not return a location")
                    else edit { r -> Schema.lat.put(r, Math.round(lat * 100) / 100.0); Schema.lon.put(r, Math.round(lon * 100) / 100.0) }
                }
            }
            note("The background pictures follow the real sunrise and sunset here.")
    }
    }
}
