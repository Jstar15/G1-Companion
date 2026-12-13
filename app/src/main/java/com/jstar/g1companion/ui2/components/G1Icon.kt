package com.jstar.g1companion.ui2.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.decode.SvgDecoder
import coil.request.ImageRequest
import com.jstar.g1companion.ui2.theme.G1Colors

/**
 * Renders one of the 498 SVG icons recovered from the reference APK
 * (`app/src/main/assets/ui2/svg/<name>.svg`).
 *
 * Icons are monochrome in the original and are tinted at draw time, so the shipped fill colour
 * (dark or light variant) does not matter \u2014 always use the base name.
 */
@Composable
fun G1Icon(
    name: String,
    modifier: Modifier = Modifier,
    tint: Color = G1Colors.TextPrimary
) {
    val context = LocalContext.current
    val isPng = name.endsWith(".png")
    val request = remember(name) {
        val builder = ImageRequest.Builder(context)
            .data(
                if (isPng) "file:///android_asset/ui2/png/$name"
                else "file:///android_asset/ui2/svg/$name.svg"
            )
        if (!isPng) builder.decoderFactory(SvgDecoder.Factory())
        builder.build()
    }
    AsyncImage(
        model = request,
        contentDescription = null,
        modifier = modifier,
        contentScale = ContentScale.Fit,
        colorFilter = ColorFilter.tint(tint)
    )
}

/** Multi-colour illustration (brandmark, device render) \u2014 rendered without a tint. */
@Composable
fun G1Artwork(
    name: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val request = remember(name) {
        ImageRequest.Builder(context)
            .data("file:///android_asset/ui2/svg/$name.svg")
            .decoderFactory(SvgDecoder.Factory())
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = null,
        modifier = modifier,
        contentScale = ContentScale.Fit
    )
}
