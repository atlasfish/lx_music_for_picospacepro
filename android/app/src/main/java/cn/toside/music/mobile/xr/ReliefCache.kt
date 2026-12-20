package cn.toside.music.mobile.xr

import java.io.DataInputStream
import java.io.EOFException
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
    // Bump the directory and magic when the model, preprocessing or stored fields change.
    private val parent = File(cacheDir, "lx-cover-depth")
    private val legacy = File(parent, "v1")
    private val dir = File(parent, "v2")
    private val pending = File(dir, ".pending")

    private companion object {
        const val LEGACY_MAGIC = 0x4c585201
        const val MAGIC = 0x4c585202
        const val SOFT_COUNT = DepthRelief.SIDE * DepthRelief.SIDE
        const val DETAIL_COUNT = CoverField.SIDE * CoverField.SIDE
        const val HEADER_SIZE = 8
        val keyPattern = Regex("[0-9a-f]{64}")
        // A replacement SpatialView can still overlap the previous worker.
        val lock = Any()
        var lastTouch = 0L
    }

    private fun ready(dir: File, create: Boolean = false): Boolean {
        for (folder in listOf(parent, dir)) {
            if (create && Files.notExists(folder.toPath(), NOFOLLOW_LINKS)) folder.mkdir()
            if (!Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS)) return false
        }
        return true
    }

    private fun entries(dir: File): List<File> {
        if (!ready(dir)) return emptyList()
        return dir.listFiles().orEmpty().filter {
            keyPattern.matches(it.name) && Files.isRegularFile(it.toPath(), NOFOLLOW_LINKS)
        }
    }

    private fun touch(file: File) {
        // Distinguish hits within one clock tick even on a warm cache.
        lastTouch = maxOf(System.currentTimeMillis(), lastTouch + 1)
        file.setLastModified(lastTouch)
    }

    private fun checksum(key: String, bytes: ByteArray) = CRC32().apply {
        update(key.toByteArray(Charsets.US_ASCII))
        update(bytes, HEADER_SIZE, bytes.size - HEADER_SIZE)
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

    private fun readVersion(key: String, dir: File, magic: Int, detailCount: Int) = bestEffort<CoverField?>(null) {
        if (!ready(dir)) return@bestEffort null
        val file = File(dir, key)
        val path = file.toPath()
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) return@bestEffort null
        val bytes = ByteArray(HEADER_SIZE + SOFT_COUNT + detailCount)
        val complete = try {
            file.length() == bytes.size.toLong() &&
                DataInputStream(Files.newInputStream(path, NOFOLLOW_LINKS)).use {
                    it.readFully(bytes)
                    it.read() == -1
                }
        } catch (_: EOFException) {
            false
        }
        val header = ByteBuffer.wrap(bytes)
        if (!complete || header.int != magic || header.int != checksum(key, bytes)) {
            file.delete()
            return@bestEffort null
        }
        touch(file)
        val soft = FloatArray(SOFT_COUNT) {
            (bytes[it + HEADER_SIZE].toInt() and 255) / 255f * DepthRelief.HEIGHT
        }
        val detail = if (detailCount == 0) null else bytes.copyOfRange(HEADER_SIZE + SOFT_COUNT, bytes.size)
        CoverField(soft, detail)
    }

    fun read(key: String): CoverField? = synchronized(lock) {
        if (maxEntries <= 0 || !keyPattern.matches(key)) return@synchronized null
        readVersion(key, dir, MAGIC, DETAIL_COUNT) ?: readVersion(key, legacy, LEGACY_MAGIC, 0)
    }

    fun write(key: String, field: CoverField) = bestEffort(Unit) {
        val detail = field.detail ?: return@bestEffort
        if (maxEntries <= 0 || !keyPattern.matches(key) || field.soft.size != SOFT_COUNT ||
            detail.size != DETAIL_COUNT || field.soft.any { it !in 0f..DepthRelief.HEIGHT } ||
            !ready(dir, create = true)) return@bestEffort
        val file = File(dir, key)
        val path = file.toPath()
        if (Files.exists(path, NOFOLLOW_LINKS) && !Files.isRegularFile(path, NOFOLLOW_LINKS)) return@bestEffort
        val bytes = ByteArray(HEADER_SIZE + SOFT_COUNT + DETAIL_COUNT)
        for (i in field.soft.indices) {
            bytes[i + HEADER_SIZE] = (field.soft[i] / DepthRelief.HEIGHT * 255f).roundToInt().toByte()
        }
        detail.copyInto(bytes, HEADER_SIZE + SOFT_COUNT)
        ByteBuffer.wrap(bytes).putInt(MAGIC).putInt(checksum(key, bytes))
        // The shared staging file also bounds leftovers after a process death.
        if (Files.isRegularFile(pending.toPath(), NOFOLLOW_LINKS)) pending.delete()
        val output = Files.newOutputStream(pending.toPath(), CREATE_NEW)
        try {
            output.use { it.write(bytes) }
            Files.move(pending.toPath(), path, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            pending.delete()
        }
        touch(file)
        if (ready(legacy)) {
            val old = File(legacy, key)
            if (Files.isRegularFile(old.toPath(), NOFOLLOW_LINKS)) old.delete()
        }
        val others = (entries(dir) + entries(legacy)).filter { it != file }
        if (others.size >= maxEntries) {
            // Read each timestamp once, even when Android is trimming the directory.
            others.map { it to it.lastModified() }.sortedBy { it.second }
                .take(others.size - maxEntries + 1).forEach { it.first.delete() }
        }
    }

    fun clear() = bestEffort(Unit) {
        for (version in listOf(legacy, dir)) {
            if (!ready(version)) continue
            entries(version).forEach { it.delete() }
            val staged = File(version, ".pending")
            if (Files.isRegularFile(staged.toPath(), NOFOLLOW_LINKS)) staged.delete()
        }
    }
}
