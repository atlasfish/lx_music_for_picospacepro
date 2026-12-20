package cn.toside.music.mobile.xr

import java.nio.file.Files
import java.util.concurrent.Executors
import kotlin.math.abs

fun main() {
    val root = Files.createTempDirectory("lx-relief-test").toFile()
    try {
        val dir = root.resolve("lx-cover-depth/v1")
        val a = "a".repeat(64)
        val b = "b".repeat(64)
        val c = "c".repeat(64)
        val count = DepthRelief.SIDE * DepthRelief.SIDE
        val map = FloatArray(count) { it.toFloat() / (count-1) * DepthRelief.HEIGHT }
        val cache = ReliefCache(root, 2)
        val other = ReliefCache(root, 2)
        check(cache.read(a) == null)
        cache.clear()
        check(!dir.exists())
        val outside = root.resolve("untouched").apply { writeText("keep") }
        for (key in listOf("", "A".repeat(64), a+"0", "../../untouched", "z".repeat(64))) {
            cache.write(key, map)
            check(cache.read(key) == null)
        }
        cache.write(a, FloatArray(1))
        cache.write(a, map.copyOf().also { it[0] = Float.NaN })
        cache.write(a, map.copyOf().also { it[0] = -.001f })
        cache.write(a, map.copyOf().also { it[0] = DepthRelief.HEIGHT*2 })
        ReliefCache(root, 0).write(b, map)
        check(!dir.exists())

        cache.write(a, map)
        val file = dir.resolve(a)
        val original = file.readBytes()
        check(original.size == count+8)
        val decoded = checkNotNull(ReliefCache(root).read(a))
        check(decoded.size == count)
        check(decoded.indices.all { abs(decoded[it]-map[it]) <= DepthRelief.HEIGHT/510f + 1e-9f })
        check(decoded.first() == 0f && decoded.last() == DepthRelief.HEIGHT)
        other.write(a, map.reversedArray())
        check(cache.read(a)?.first() == DepthRelief.HEIGHT)
        for (bad in listOf(original.copyOf(4), original + 0.toByte(),
            original.copyOf().also { it[3]++ }, original.copyOf().also { it[99]++ })) {
            file.writeBytes(bad)
            check(cache.read(a) == null)
        }
        dir.resolve(b).writeBytes(original)
        check(cache.read(b) == null) // correct payload under the wrong key
        dir.resolve(".pending").writeText("interrupted")
        cache.write(a, map)
        check(!dir.resolve(".pending").exists())
        other.write(b, map)
        check(cache.read(a) != null)
        other.write(c, map)
        check(cache.read(b) == null && cache.read(a) != null && cache.read(c) != null)
        check(dir.listFiles()!!.size == 2)

        val workers = Executors.newFixedThreadPool(3)
        try {
            val jobs = List(18) { i ->
                workers.submit {
                    val client = if (i%2 == 0) cache else other
                    client.write(a, if (i%3 == 0) map else map.reversedArray())
                    val read = checkNotNull(client.read(a))
                    check(read.contentEquals(decoded) || read.contentEquals(decoded.reversedArray()))
                }
            }
            jobs.forEach { it.get() }
        } finally {
            workers.shutdownNow()
        }
        val unrelated = dir.resolve("unrelated").apply { writeText("keep") }
        other.clear()
        check(cache.read(a) == null && cache.read(c) == null)
        check(unrelated.readText() == "keep" && outside.readText() == "keep")
        check(dir.deleteRecursively())
        check(cache.read(a) == null)
        dir.writeText("directory unavailable")
        cache.write(a, map)
        check(cache.read(a) == null && dir.readText() == "directory unavailable")
        check(dir.delete())
        cache.write(a, map)
        check(other.read(a) != null)
        println("PASS relief cache restart, quantization, corruption, LRU, concurrent writes, clear and recovery")
    } finally {
        root.deleteRecursively()
    }
}
