package hu.otthon.launcher

import hu.otthon.launcher.media.NasStore
import java.io.File

/** A folder in place of the Network Storage's. */
class FolderShelf(val dir: File) : NasStore.Shelf {
    fun at(path: String) = File(dir, path.replace('\\', '/'))
    override fun read(path: String, most: Long) = at(path).takeIf { it.isFile && it.length() <= most }?.readBytes()
    override fun write(path: String, bytes: ByteArray) { at(path).apply { parentFile!!.mkdirs() }.writeBytes(bytes) }
    override fun append(path: String, bytes: ByteArray, most: Long) { at(path).apply { parentFile!!.mkdirs() }.appendBytes(bytes) }
    override fun delete(path: String) { at(path).delete() }
    override fun list(dir: String) = at(dir).listFiles().orEmpty().filter { it.isFile }.map { NasStore.Entry(it.name, it.length(), it.lastModified()) }
}

/** Work that is never done on the main thread, which the tests run on. */
fun <T> away(block: () -> T): T {
    var r: Result<T>? = null
    Thread { r = runCatching(block) }.apply { start(); join(60_000) }
    return r!!.getOrThrow()
}

/** The launcher's folder on the Network Storage, empty; put away with [NasStore.shelf] = null. */
fun shelf(ctx: android.content.Context, name: String = "nas"): FolderShelf = FolderShelf(File(ctx.codeCacheDir, name).apply { deleteRecursively(); mkdirs() }).also { s ->
    NasStore.shelf = { s }
    NasStore.forget()
}
