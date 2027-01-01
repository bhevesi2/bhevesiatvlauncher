package hu.otthon.launcher.base

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * The Home Assistant token, the network folders' passwords and the TMDB key: in the app's own
 * storage, which no other app can read (the settings file is on the shared storage, readable on
 * Android 9 by any app with storage access), and encrypted there ([SecretBox]) with a key that
 * never leaves the TV's keystore. Written into the settings file (over ADB, say), they are moved
 * here the next time it is read. Every screen still finds them in the settings as before.
 */
object Secrets {
    private var memo: JSONObject? = null
    private var memoRaw: String? = null

    internal fun file(ctx: Context) = File(ctx.filesDir, "secrets.json")

    private val inProcess = Any()
    private val held = ThreadLocal<Int>()

    /**
     * The button service runs in a process of its own: one at a time, across both. Within one
     * process the threads take turns first (a second file lock taken by the same process is
     * refused, not waited for); a thread that already holds it goes straight on.
     */
    private inline fun <T> locked(ctx: Context, work: () -> T): T = synchronized(inProcess) {
        val depth = held.get() ?: 0
        if (depth > 0) return@synchronized work()
        val lock = java.io.RandomAccessFile(File(ctx.filesDir, "secrets.lock"), "rw")
        held.set(1)
        val fl = try { lock.channel.lock() } catch (e: Exception) { null }
        try {
            work()
        } finally {
            held.set(0)
            try { fl?.release() } catch (e: Exception) { }
            try { lock.close() } catch (e: Exception) { }
        }
    }

    /** The keystore key that seals the secrets, made the first time under the shared lock. */
    fun boxKey(ctx: Context): javax.crypto.SecretKey = SecretBox.existing() ?: locked(ctx) { SecretBox.create() }

    private fun raw(ctx: Context): String = try {
        val f = file(ctx)
        if (f.exists()) f.readText() else ""
    } catch (e: Exception) { "" }

    /**
     * The secrets in [text]: null when they are there but cannot be read now (the keystore
     * failing), so that nothing is written over them. A sealed file whose key is gone for good
     * (the TV was reset) reads as empty: those secrets cannot come back.
     */
    private fun decode(text: String): JSONObject? {
        if (text.isBlank()) return JSONObject()
        val raw = try { JSONObject(text) } catch (e: Exception) { return JSONObject() }
        if (!SecretBox.isSealed(raw)) return raw
        val key = try { SecretBox.existing() } catch (e: Exception) {
            android.util.Log.w("OtthonSecrets", "keystore not readable now: ${e.javaClass.simpleName}")
            return null
        }
        if (key == null) {
            android.util.Log.w("OtthonSecrets", "the key of the kept secrets is gone")
            return JSONObject()
        }
        return try {
            JSONObject(SecretBox.open(raw, key))
        } catch (e: Exception) {
            android.util.Log.w("OtthonSecrets", "can't open the kept secrets: ${e.javaClass.simpleName}")
            null
        }
    }

    /** The secrets, as the file has them now (compared by its text, not by its time). */
    @Synchronized
    private fun all(ctx: Context): JSONObject {
        val text = raw(ctx)
        if (text == memoRaw) memo?.let { return JSONObject(it.toString()) }
        val j = decode(text) ?: return JSONObject()
        memo = j
        memoRaw = text
        // kept in plain text by an older launcher: sealed now
        if (text.isNotBlank() && j.length() > 0 && !SecretBox.isSealed(try { JSONObject(text) } catch (e: Exception) { JSONObject() })) {
            try { update(ctx) { } } catch (e: Exception) { }
        }
        return JSONObject(j.toString())
    }

    /**
     * Reads, changes and writes the secrets as one step, under the lock both processes share:
     * a change made meanwhile by the other process or another thread is never written over.
     * Nothing is written when nothing changed (and the file is already sealed).
     */
    private fun update(ctx: Context, change: (JSONObject) -> Unit) {
        val key = try { boxKey(ctx) } catch (e: Exception) {
            android.util.Log.w("OtthonSecrets", "keystore unavailable, kept unencrypted: ${e.javaClass.simpleName}")
            null
        }
        locked(ctx) {
            val text = raw(ctx)
            val s = decode(text)
            if (s == null) {
                android.util.Log.w("OtthonSecrets", "not written: the kept secrets can't be read now")
                return@locked
            }
            val before = s.toString()
            change(s)
            val sealedNow = text.isNotBlank() && SecretBox.isSealed(try { JSONObject(text) } catch (e: Exception) { JSONObject() })
            if (s.toString() == before && (sealedNow || key == null || s.length() == 0)) return@locked
            val out = if (key != null) try { SecretBox.seal(s.toString(), key).toString() } catch (e: Exception) { s.toString() } else s.toString()
            val f = file(ctx)
            val tmp = File(f.path + ".tmp")
            tmp.writeText(out)
            if (!tmp.renameTo(f)) {
                f.writeText(out)
                tmp.delete()
            }
        }
        synchronized(this) { memoRaw = null; memo = null }
    }

    private fun nasPassword(j: JSONObject): String = j.optJSONObject("nas")?.optString("password", "") ?: ""

    /** True when the settings carry a secret of their own. */
    fun hasAny(j: JSONObject): Boolean = j.optString("ha_token", "").isNotBlank() || nasPassword(j).isNotEmpty() || photosKey(j).isNotEmpty()

    /** The photo server's key, when it was written into the settings file (over ADB). */
    private fun photosKey(j: JSONObject): String = j.optJSONObject("photos")?.optString("key", "")?.trim() ?: ""

    /** The settings without their secrets. */
    fun strip(j: JSONObject): JSONObject {
        j.remove("ha_token")
        j.optJSONObject("nas")?.remove("password")
        j.optJSONObject("photos")?.remove("key")
        return j
    }

    /** Keeps the secrets found in [j] and returns [j] without them. */
    fun extract(ctx: Context, j: JSONObject): JSONObject {
        val token = j.optString("ha_token", "").trim()
        val pass = nasPassword(j)
        val photos = photosKey(j)
        if (token.isNotEmpty() || pass.isNotEmpty() || photos.isNotEmpty()) update(ctx) { s ->
            if (token.isNotEmpty()) s.put("ha_token", token)
            if (pass.isNotEmpty()) s.put("nas_password", pass)
            if (photos.isNotEmpty()) s.put("immich_key", photos)
        }
        return strip(j)
    }

    /** A secret of its own kind (a media source's password, the TMDB key): empty when there is none. */
    fun get(ctx: Context, key: String): String = all(ctx).optString(key, "")

    fun put(ctx: Context, key: String, value: String) = update(ctx) { s ->
        if (value.isEmpty()) s.remove(key) else s.put(key, value)
    }

    /** Puts the kept secrets back into settings just read. */
    fun merge(ctx: Context, j: JSONObject) {
        val s = all(ctx)
        s.optString("ha_token", "").takeIf { it.isNotEmpty() }?.let { j.put("ha_token", it) }
        val pass = s.optString("nas_password", "")
        if (pass.isNotEmpty()) j.optJSONObject("nas")?.put("password", pass)
    }
}

/**
 * Sealing the secrets: AES-256-GCM, with a key made in the TV's Android keystore that cannot be
 * read out (not by the launcher either, nor carried by a backup); a fresh IV for every write.
 */
object SecretBox {
    private const val ALIAS = "otthon_secrets"
    private const val VERSION = 2

    fun isSealed(j: JSONObject) = j.optInt("v", 0) == VERSION && j.has("data") && j.has("iv")

    /** The keystore's key, if it was made. */
    fun existing(): javax.crypto.SecretKey? {
        val ks = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return ks.getKey(ALIAS, null) as? javax.crypto.SecretKey
    }

    /** A new keystore key (the caller holds the lock both processes share). */
    @Synchronized
    fun create(): javax.crypto.SecretKey {
        existing()?.let { return it }
        val gen = javax.crypto.KeyGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(android.security.keystore.KeyGenParameterSpec.Builder(ALIAS,
            android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build())
        return gen.generateKey()
    }

    fun seal(plain: String, key: javax.crypto.SecretKey): JSONObject {
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        c.init(javax.crypto.Cipher.ENCRYPT_MODE, key)
        val data = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        val b64 = java.util.Base64.getEncoder()
        return JSONObject().put("v", VERSION).put("alg", "AES-256-GCM").put("iv", b64.encodeToString(c.iv)).put("data", b64.encodeToString(data))
    }

    fun open(box: JSONObject, key: javax.crypto.SecretKey): String {
        val b64 = java.util.Base64.getDecoder()
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        c.init(javax.crypto.Cipher.DECRYPT_MODE, key, javax.crypto.spec.GCMParameterSpec(128, b64.decode(box.getString("iv"))))
        return String(c.doFinal(b64.decode(box.getString("data"))), Charsets.UTF_8)
    }
}
