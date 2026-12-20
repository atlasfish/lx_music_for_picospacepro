package cn.toside.music.mobile.xr

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.zip.CRC32
import kotlin.math.abs
import kotlin.math.roundToInt

private fun writeLegacy(dir: File, key: String, soft: FloatArray): File {
    check(dir.isDirectory || dir.mkdirs())
    val values = ByteArray(soft.size) { (soft[it] / DepthRelief.HEIGHT * 255f).roundToInt().toByte() }
    val crc = CRC32().apply {
        update(key.toByteArray(Charsets.US_ASCII))
        update(values)
    }
    return dir.resolve(key).apply {
        writeBytes(ByteBuffer.allocate(8 + values.size).putInt(0x4c585201).putInt(crc.value.toInt()).put(values).array())
    }
}

fun main() {
    val root = Files.createTempDirectory("lx-relief-test").toFile()
    try {
        val legacy = root.resolve("lx-cover-depth/v1")
        val dir = root.resolve("lx-cover-depth/v2")
        val a = "a".repeat(64)
        val b = "b".repeat(64)
        val c = "c".repeat(64)
        val count = DepthRelief.SIDE * DepthRelief.SIDE
        val map = FloatArray(count) { it.toFloat() / (count-1) * DepthRelief.HEIGHT }
        val detail = ByteArray(CoverField.SIDE * CoverField.SIDE) { it.toByte() }
        val field = CoverField(map, detail)
        val reversed = CoverField(map.reversedArray(), detail.reversedArray())
        val cache = ReliefCache(root, 2)
        val other = ReliefCache(root, 2)
        check(cache.read(a) == null)
        cache.clear()
        check(!dir.exists())
        val outside = root.resolve("untouched").apply { writeText("keep") }
        for (key in listOf("", "A".repeat(64), a+"0", "../../untouched", "z".repeat(64))) {
            cache.write(key, field)
            check(cache.read(key) == null)
        }
        cache.write(a, CoverField(FloatArray(1), detail))
        cache.write(a, CoverField(map.copyOf().also { it[0] = Float.NaN }, detail))
        cache.write(a, CoverField(map.copyOf().also { it[0] = -.001f }, detail))
        cache.write(a, CoverField(map.copyOf().also { it[0] = DepthRelief.HEIGHT*2 }, detail))
        cache.write(a, CoverField(map, ByteArray(1)))
        ReliefCache(root, 0).write(b, field)
        check(!dir.exists())

        val old = writeLegacy(legacy, a, map)
        val legacyField = checkNotNull(cache.read(a))
        check(legacyField.detail == null)
        check(ReliefCache(root, 0).read(a) == null)
        cache.write(a, legacyField)
        check(old.isFile && !dir.exists())
        check(dir.mkdir())
        val blocked = dir.resolve(a)
        check(blocked.mkdir())
        cache.write(a, field)
        check(cache.read(a)?.detail == null && old.isFile && blocked.isDirectory)
        check(blocked.delete())
        cache.write(a, field)
        check(!old.exists())
        val file = dir.resolve(a)
        val original = file.readBytes()
        check(original.size == count+detail.size+8)
        val restored = checkNotNull(ReliefCache(root).read(a))
        val decoded = restored.soft
        check(restored.detail?.contentEquals(detail) == true)
        check(legacyField.soft.contentEquals(decoded))
        check(decoded.size == count)
        check(decoded.indices.all { abs(decoded[it]-map[it]) <= DepthRelief.HEIGHT/510f + 1e-9f })
        check(decoded.first() == 0f && decoded.last() == DepthRelief.HEIGHT)
        other.write(a, reversed)
        writeLegacy(legacy, a, map)
        check(cache.read(a)?.soft?.first() == DepthRelief.HEIGHT)
        file.writeBytes(original.copyOf().also { it[it.lastIndex]++ })
        check(cache.read(a)?.detail == null && !file.exists())
        check(old.delete())
        for (bad in listOf(original.copyOf(4), original + 0.toByte(),
            original.copyOf().also { it[3]++ }, original.copyOf().also { it[99]++ })) {
            file.writeBytes(bad)
            check(cache.read(a) == null)
        }
        dir.resolve(b).writeBytes(original)
        check(cache.read(b) == null) // correct payload under the wrong key
        dir.resolve(".pending").writeText("interrupted")
        cache.write(a, field)
        check(!dir.resolve(".pending").exists())
        val oldB = writeLegacy(legacy, b, map)
        val oldTime = checkNotNull(dir.resolve(a).lastModified().takeIf { it > 10_000L }) - 10_000L
        check(oldB.setLastModified(oldTime))
        check(cache.read(a) != null)
        other.write(c, field)
        check(cache.read(b) == null && cache.read(a) != null && cache.read(c) != null)
        check(dir.listFiles()!!.size == 2)
        writeLegacy(legacy, b, map)
        check(dir.resolve(c).setLastModified(oldTime))
        check(cache.read(b)?.detail == null)
        other.write(a, field)
        check(cache.read(c) == null && cache.read(b) != null && cache.read(a) != null)

        val workers = Executors.newFixedThreadPool(3)
        try {
            val jobs = List(18) { i ->
                workers.submit {
                    val client = if (i%2 == 0) cache else other
                    client.write(a, if (i%3 == 0) field else reversed)
                    val read = checkNotNull(client.read(a))
                    if (read.soft.contentEquals(decoded)) {
                        check(read.detail?.contentEquals(detail) == true)
                    } else {
                        check(read.soft.contentEquals(decoded.reversedArray()))
                        check(read.detail?.contentEquals(detail.reversedArray()) == true)
                    }
                }
            }
            jobs.forEach { it.get() }
        } finally {
            workers.shutdownNow()
        }
        val unrelated = dir.resolve("unrelated").apply { writeText("keep") }
        val oldUnrelated = legacy.resolve("unrelated").apply { writeText("keep") }
        val stale = legacy.resolve(".pending").apply { writeText("interrupted") }
        val link = dir.resolve(c)
        val haveLink = try {
            Files.createSymbolicLink(link.toPath(), outside.toPath())
            true
        } catch (_: IOException) {
            false // Some Windows installations restrict symlink creation.
        } catch (_: UnsupportedOperationException) {
            false
        }
        if (haveLink) {
            cache.write(c, field)
            check(cache.read(c) == null && Files.isSymbolicLink(link.toPath()))
        }
        other.clear()
        check(cache.read(a) == null && cache.read(c) == null)
        check(cache.read(b) == null && !stale.exists())
        check(unrelated.readText() == "keep" && oldUnrelated.readText() == "keep" && outside.readText() == "keep")
        if (haveLink) {
            check(Files.isSymbolicLink(link.toPath()))
            Files.delete(link.toPath())
        }
        check(dir.deleteRecursively())
        check(cache.read(a) == null)
        dir.writeText("directory unavailable")
        cache.write(a, field)
        check(cache.read(a) == null && dir.readText() == "directory unavailable")
        check(dir.delete())
        cache.write(a, field)
        check(other.read(a) != null)
        println("PASS relief cache v1 compatibility, v2 upgrade, quantization, corruption, mixed LRU, concurrency and cleanup")
    } finally {
        root.deleteRecursively()
    }
}
