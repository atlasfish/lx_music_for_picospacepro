package cn.toside.music.mobile.xr

/** The original sleeve heights and optional quantized relative inverse depth. */
internal class CoverField(val soft: FloatArray, val detail: ByteArray?) {
    companion object {
        const val SIDE = 126
    }
}
