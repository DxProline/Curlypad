package com.dxproline.editor.plugins

import com.dxproline.editor.data.storage.replaceFile
import com.dxproline.editor.data.storage.syncFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.CancellationException

internal enum class Step { DOWNLOADED, WRITE, STAGED, RENAMED, ACTIVATED, REMOVED }

/** Blocking operations for a background worker. Only the atomic pointer publishes a complete version. */
class PluginStore internal constructor(
    filesDir: File, private val current: String, catalog: List<Release>, private val download: Download,
    private val limits: Limits = Limits(), private val point: (Step) -> Unit = {}
) {
    constructor(filesDir: File, editorVersion: String, catalog: List<Release> = PluginCatalog.releases) :
        this(filesDir, editorVersion, catalog, HttpsDownload())

    enum class Result { INSTALLED, CANCELLED, FAILED, NOT_LISTED, INCOMPATIBLE, NOT_NEWER }

    private val root = File(filesDir, "plugins")
    private val available = catalog.associateBy { it.id }
    private val directoryName = Regex("[a-z][a-z0-9_-]{0,62}@[a-f0-9-]{36}")
    private val pointerName = Regex("[a-z][a-z0-9_-]{0,62}\\.active")

    init {
        require(available.size == catalog.size)
        versionCompare(current, current)
        cleanup()
    }

    private fun pointer(id: String) = File(root, "$id.active").also { require(pointerName.matches(it.name) && it.parentFile == root) }

    private fun active(pointer: File): File {
        require(pointer.length() in 1..128L && !Files.isSymbolicLink(pointer.toPath()))
        val name = pointer.readText()
        require(directoryName.matches(name) && name.substringBefore('@') == pointer.nameWithoutExtension)
        return File(root, name).also { require(!Files.isSymbolicLink(it.toPath())) }
    }

    private fun erase(file: File) {
        if (!Files.isSymbolicLink(file.toPath()) && file.isDirectory) file.listFiles()?.forEach(::erase)
        file.delete()
    }

    /** If an activation record cannot be read, keep all complete versions for recovery. */
    fun cleanup() = synchronized(lock) {
        val files = root.listFiles() ?: return@synchronized
        val live = try {
            files.filter { pointerName.matches(it.name) }.mapTo(HashSet()) { active(it).name }
        } catch (_: Exception) { null }
        for (f in files) {
            if (f.name.startsWith(".stage-") || f.name.startsWith(".zip-") ||
                f.name.endsWith(".active.new") ||
                live != null && directoryName.matches(f.name) && f.name !in live) erase(f)
        }
    }

    /** Does not wait for a download that is under way. The pointer to a version changes at once. */
    fun installed(): List<PluginInfo> = run {
        root.listFiles().orEmpty().filter { pointerName.matches(it.name) }.mapNotNull { p ->
            try {
                val dir = active(p)
                PluginInfo.read(dir).takeIf { it.id == p.nameWithoutExtension && File(dir, it.entry).isFile }
            } catch (_: Exception) { null }
        }.sortedBy { it.id }
    }

    /** The files of the active version. */
    fun folder(id: String): File? = try { active(pointer(id)).takeIf { File(it, "worker.js").isFile } } catch (_: Exception) { null }

    fun updates(): List<Release> = installed().mapNotNull { info ->
        available[info.id]?.takeIf { versionCompare(it.version, info.version) > 0 }
    }

    fun remove(id: String): Boolean = synchronized(lock) {
        try {
            val p = pointer(id)
            if (!Files.deleteIfExists(p.toPath())) return@synchronized false
            syncFolder(root)
            point(Step.REMOVED)
            cleanup()
            true
        } catch (_: Exception) { false }
    }

    /** Download, check, extract, validate, rename and finally switch the active version. */
    internal fun install(
        id: String, cancelled: () -> Boolean = { false }, source: Download = download, progress: (Long, Long) -> Unit = { _, _ -> }
    ): Result = synchronized(lock) {
        val release = available[id] ?: return@synchronized Result.NOT_LISTED
        val nonce = UUID.randomUUID()
        val zip = File(root, ".zip-$nonce")
        val stage = File(root, ".stage-$nonce")
        val target = File(root, "$id@$nonce")
        try {
            val previous = installed().firstOrNull { it.id == id }
            if (previous != null && versionCompare(release.version, previous.version) <= 0) return@synchronized Result.NOT_NEWER
            checkActive(cancelled)
            require(root.mkdirs() || root.isDirectory)
            require(zip.createNewFile())
            downloadZip(source, release, zip, cancelled, progress)
            point(Step.DOWNLOADED)
            require(stage.mkdir())
            val manifest = unpack(zip, stage, limits, cancelled, point)
            require(manifest.id == release.id && manifest.version == release.version)
            if (versionCompare(current, manifest.minCurlypadVersion) < 0) return@synchronized Result.INCOMPATIBLE
            point(Step.STAGED)
            checkActive(cancelled)
            Files.move(stage.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            syncFolder(root)
            point(Step.RENAMED)
            checkActive(cancelled)
            replaceFile(pointer(id), target.name.toByteArray())
            point(Step.ACTIVATED)
            cleanup()
            Result.INSTALLED
        } catch (_: CancellationException) {
            Result.CANCELLED
        } catch (_: Exception) {
            Result.FAILED
        } finally {
            zip.delete()
            erase(stage)
        }
    }

    private companion object {
        val lock = Any()
    }
}
