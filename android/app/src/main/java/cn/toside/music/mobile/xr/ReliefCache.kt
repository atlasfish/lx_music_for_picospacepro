package cn.toside.music.mobile.xr

import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.util.zip.CRC32
import kotlin.math.roundToInt

/** Best-effort disk cache. Call on an IO worker, never from a scene update. */
internal class ReliefCache(cacheDir: File, private val maxEntries: Int = 256) {
    // Bump both versions when the model, preprocessing or mesh parameters change.
    private val parent = File(cacheDir, "lx-cover-depth")
    private val dir = File(parent, "v1")
    private val pending = File(dir, ".pending")

    private companion object {
        const val MAGIC = 0x4c585201 // LXR, version 1
        const val COUNT = DepthRelief.SIDE * DepthRelief.SIDE
        const val SIZE = 8 + COUNT
        val keyPattern = Regex("[0-9a-f]{64}")
        // A replacement SpatialView can still overlap the previous worker.
        val lock = Any()
        var lastTouch = 0L
    }

    private fun ready(create: Boolean): Boolean {
        for (folder in listOf(parent, dir)) {
            if (create && Files.notExists(folder.toPath(), NOFOLLOW_LINKS)) folder.mkdir()
            if (!Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS)) return false
        }
        return true
    }

    private fun entries() = dir.listFiles().orEmpty().filter {
        keyPattern.matches(it.name) && Files.isRegularFile(it.toPath(), NOFOLLOW_LINKS)
    }

    private fun touch(file: File) {
        // Distinguish hits within one clock tick even on a warm cache.
        lastTouch = maxOf(System.currentTimeMillis(), lastTouch + 1)
        file.setLastModified(lastTouch)
    }

    private fun checksum(key: String, bytes: ByteArray) = CRC32().apply {
        update(key.toByteArray(Charsets.US_ASCII))
        update(bytes, 8, COUNT)
    }.value.toInt()

    private inline fun <T> bestEffort(fallback: T, block: () -> T): T = synchronized(lock) {
        try {
            block()
        } catch (_: IOException) {
            fallback
        } catch (_: SecurityException) {
            fallback
        } catch (_: UnsupportedOperationException) {
            fallback
        }
    }

    fun read(key: String): FloatArray? = bestEffort<FloatArray?>(null) {
        if (maxEntries <= 0 || !keyPattern.matches(key) || !ready(false)) return@bestEffort null
        val file = File(dir, key)
        if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) return@bestEffort null
        val bytes = ByteArray(SIZE)
        val complete = file.length() == SIZE.toLong() && DataInputStream(file.inputStream()).use {
            it.readFully(bytes)
            it.read() == -1
        }
        val header = ByteBuffer.wrap(bytes)
        if (!complete || header.int != MAGIC || header.int != checksum(key, bytes)) {
            file.delete()
            return@bestEffort null
        }
        touch(file)
        FloatArray(COUNT) { (bytes[it+8].toInt() and 255) / 255f * DepthRelief.HEIGHT }
    }

    fun write(key: String, heights: FloatArray) = bestEffort(Unit) {
        if (maxEntries <= 0 || !keyPattern.matches(key) || heights.size != COUNT ||
            heights.any { it !in 0f..DepthRelief.HEIGHT } || !ready(true)) return@bestEffort
        val bytes = ByteArray(SIZE)
        for (i in heights.indices) {
            bytes[i+8] = (heights[i] / DepthRelief.HEIGHT * 255f).roundToInt().toByte()
        }
        ByteBuffer.wrap(bytes).putInt(MAGIC).putInt(checksum(key, bytes))
        val file = File(dir, key)
        // The shared staging file also bounds leftovers after a process death.
        if (Files.isRegularFile(pending.toPath(), NOFOLLOW_LINKS)) pending.delete()
        val output = Files.newOutputStream(pending.toPath(), CREATE_NEW)
        try {
            output.use { it.write(bytes) }
            Files.move(pending.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            pending.delete()
        }
        touch(file)
        val others = entries().filter { it != file }
        if (others.size >= maxEntries) {
            // Read each timestamp once, even when Android is trimming the directory.
            others.map { it to it.lastModified() }.sortedBy { it.second }
                .take(others.size - maxEntries + 1).forEach { it.first.delete() }
        }
    }

    fun clear() = bestEffort(Unit) {
        if (!ready(false)) return@bestEffort
        entries().forEach { it.delete() }
        if (Files.isRegularFile(pending.toPath(), NOFOLLOW_LINKS)) pending.delete()
    }
}
