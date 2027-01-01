package hu.otthon.launcher.ha

import hu.otthon.launcher.base.Config
import hu.otthon.launcher.lovelace.LiveHa
import org.json.JSONObject

/**
 * The states a screen shows, told by Home Assistant as they change, over one lasting connection,
 * so the screen need not ask for each of them again and again. While the line is down, or for an
 * entity it does not know, [of] is null and the caller asks as before.
 */
class LiveStates(url: String, token: String) {
    /** Told since the line was last opened: what came before it dropped may have changed meanwhile. */
    private val fresh: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val live = LiveHa(url, token, { fresh.addAll(it) }, { on -> if (!on) fresh.clear() })

    fun start(): LiveStates {
        live.start()
        return this
    }

    fun stop() = live.stop()

    fun watch(entities: Collection<String>) = live.watch(entities)

    fun of(entity: String): JSONObject? =
        if (live.connected && entity in fresh) live.states[entity]?.json() else null

    companion object {
        fun open(cfg: Config): LiveStates? = if (cfg.haEnabled) LiveStates(cfg.haUrl!!, cfg.haToken!!).start() else null
    }
}
