package cn.toside.music.mobile.xr

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import javax.imageio.ImageIO
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import kotlin.math.abs

/** Optional desktop parity check. Only processes explicitly listed local artwork.
 * A sample report contains ordinal numbers and measurements, never paths or pixels. */
private fun decode(file: File): IntArray {
    val im=checkNotNull(ImageIO.read(file))
    val n=DepthEngine.INPUT
    val thumb=BufferedImage(n,n,BufferedImage.TYPE_INT_ARGB)
    val g=thumb.createGraphics()
    try {
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.drawImage(im,0,0,n,n,null)
    } finally { g.dispose() }
    return thumb.getRGB(0,0,n,n,null,0,n)
}

fun main(args: Array<String>) {
    check(args.size>=2)
    val input=File(args[0]).inputStream().use {
        it.channel.map(FileChannel.MapMode.READ_ONLY,0,it.channel.size())
    }
    val pictures=File(args[1]).readLines().filter { it.isNotBlank() }
    val output=args.getOrNull(2)?.let { File(it).apply { mkdirs() } }
    val n=DepthEngine.INPUT
    val red=IntArray(n*n){ 0xffff0000.toInt() }
    val normalized=DepthEngine.normalize(red)
    check(abs(normalized.get(0)-(1f-.485f)/.229f)<.0001f)
    check(abs(normalized.get(n*n)+.456f/.224f)<.0001f)
    check(abs(normalized.get(2*n*n)+.406f/.225f)<.0001f)
    check(DepthEngine.fingerprint(red)==DepthEngine.fingerprint(red.copyOf()))
    check(DepthEngine.fingerprint(red).matches(Regex("[0-9a-f]{64}")))
    check(DepthEngine.fingerprint(red)!=DepthEngine.fingerprint(IntArray(n*n)))
    val cancelled=DepthTicket().also { it.cancel() }
    val start=System.nanoTime()
    DepthEngine(input).use { engine ->
        println("Engine init = ${(System.nanoTime()-start)/1_000_000} ms")
        check(engine.predict(red,cancelled)==null)
        var valid=0
        for ((index,name) in pictures.withIndex()) {
            val pixels=decode(File(name))
            val t=System.nanoTime()
            val field=engine.predict(pixels,DepthTicket())
            val ms=(System.nanoTime()-t)/1_000_000
            if (field==null) {
                println("image ${index+1} flat")
                continue
            }
            val mesh=field.soft
            check(field.detail?.size==CoverField.SIDE*CoverField.SIDE)
            val size=DepthRelief.SIDE
            check(mesh.size==size*size)
            for ((i,z) in mesh.withIndex()) {
                check(z in 0f..DepthRelief.HEIGHT)
                if (i%size==0 || i%size==size-1 || i<size || i>=size*(size-1)) check(z==0f)
                if (i%size>0) check(abs(z-mesh[i-1])<=.000761f)
                if (i>=size) check(abs(z-mesh[i-size])<=.000761f)
            }
            valid++
            if (output!=null) {
                val bytes=ByteBuffer.allocate(mesh.size*4).order(ByteOrder.LITTLE_ENDIAN)
                bytes.asFloatBuffer().put(mesh)
                File(output,"${index+1}.mesh").writeBytes(bytes.array())
                File(output,"${index+1}.depth").writeBytes(checkNotNull(field.detail))
            }
            println("image ${index+1}: $ms ms · max ${mesh.maxOrNull()!!*1000} mm")
        }
        println("PASS ${pictures.size} images · $valid usable meshes · ${pictures.size-valid} flat")
        check(valid>0)
    }
}
