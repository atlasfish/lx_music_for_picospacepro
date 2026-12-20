package cn.toside.music.mobile.xr

private val drawableName = Regex("[a-z][a-z0-9_]*")

// React Native uses asset:/// for packaged files and bare drawable names
// for release bundle images. Coil accepts Android asset and resource URIs.
internal fun roomCover(uri: String, packageName: String): String = when {
    uri.startsWith("asset:///") -> "file:///android_asset/" + uri.removePrefix("asset:///")
    drawableName.matches(uri) -> "android.resource://$packageName/drawable/$uri"
    else -> uri
}
