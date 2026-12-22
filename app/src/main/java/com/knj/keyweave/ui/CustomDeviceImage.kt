package com.knj.keyweave.ui

import android.content.ContentResolver
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val MAX_SOURCE_EDGE = 16_384
private const val MAX_SOURCE_PIXELS = 64_000_000L
private const val MAX_DECODED_EDGE = 2_048

/** The template stores only the URI. A new asset starts with an empty background. */
@Composable
internal fun rememberCustomDeviceImage(asset: String?): ImageBitmap? {
    if (asset.isNullOrEmpty()) return null
    val resolver = LocalContext.current.contentResolver
    return key(resolver, asset) {
        produceState<ImageBitmap?>(initialValue = null) {
            value = withContext(Dispatchers.IO) { loadCustomDeviceImage(resolver, asset) }
        }.value
    }
}

private fun loadCustomDeviceImage(resolver: ContentResolver, asset: String): ImageBitmap? {
    try {
        // Imported configurations can reference arbitrary URIs. Require the exact local read grant.
        val uri = Uri.parse(asset)
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority.isNullOrBlank()) return null
        if (resolver.persistedUriPermissions.none { it.isReadPermission && it.uri == uri }) return null

        val source = ImageDecoder.createSource(resolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val width = info.size.width
            val height = info.size.height
            require(width in 1..MAX_SOURCE_EDGE && height in 1..MAX_SOURCE_EDGE)
            require(width.toLong() * height <= MAX_SOURCE_PIXELS)
            val longest = maxOf(width, height)
            if (longest > MAX_DECODED_EDGE) {
                val scale = MAX_DECODED_EDGE.toDouble() / longest
                decoder.setTargetSize(
                    (width * scale).roundToInt().coerceAtLeast(1),
                    (height * scale).roundToInt().coerceAtLeast(1),
                )
            }
        }.asImageBitmap()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // Documents can be removed, permissions revoked, or image data invalid.
        return null
    }
}
