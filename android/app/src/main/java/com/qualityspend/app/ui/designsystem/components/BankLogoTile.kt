package com.qualityspend.app.ui.designsystem.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.shared.display.BankLogoModel

/**
 * Where [BankLogoTile] gets its images (the app: `BankLogoLoader`, no auth header, HTTP + memory cache). Logos are
 * decoration: [load] returns null on any failure, never throws, and never produces an error message.
 */
interface BankLogos {
    /** The decoded logo if it's already in memory (synchronous, so a cached logo shows on the first frame). */
    fun cached(url: String): ImageBitmap?

    /** Fetches and decodes [url] (relative to the API base), sized toward [sizePx]; null when it can't. */
    suspend fun load(url: String, sizePx: Int): ImageBitmap?

    /** No images at all (previews, and Paparazzi unless a test provides some): every tile shows its fallback. */
    object None : BankLogos {
        override fun cached(url: String): ImageBitmap? = null
        override suspend fun load(url: String, sizePx: Int): ImageBitmap? = null
    }
}

/** Provided once at the app's root (`MainActivity`); defaults to [BankLogos.None]. */
val LocalBankLogos = staticCompositionLocalOf<BankLogos> { BankLogos.None }

/** [BankLogoTile]'s sizes: [Row] for Overview's bank rows and the pinned re-auth rows, [Card] for Accounts' bank cards. */
enum class BankTileSize(val tile: Dp, val logo: Dp, val radius: Dp) {
    Row(28.dp, 20.dp, 6.dp),
    Card(40.dp, 28.dp, 8.dp),
}

/**
 * A bank's logo on its brand plate (design/bank-logos/plan.md §2.2): [IconTile] with the plate color from shared
 * `AccountsDisplay.bankLogo` (opaque, the same in light and dark; a hairline when there's no brand color) and the logo
 * inside, decorative. With no [logo], while it loads, or when it fails: [fallback] (today's icon or tile), centered in
 * the same [size] footprint so nothing moves when the logo arrives. Never a tap target or a state signal.
 */
@Composable
fun BankLogoTile(logo: BankLogoModel?, size: BankTileSize, modifier: Modifier = Modifier, fallback: @Composable () -> Unit) {
    val logos = LocalBankLogos.current
    val url = logo?.url
    val px = with(LocalDensity.current) { size.logo.roundToPx() }
    val image = remember(url, logos) { mutableStateOf(url?.let(logos::cached)) }
    LaunchedEffect(url, logos, px) {
        if (url != null && image.value == null) image.value = logos.load(url, px)
    }
    val bitmap = image.value
    if (logo == null || bitmap == null) {
        Box(modifier.size(size.tile), contentAlignment = Alignment.Center) { fallback() }
        return
    }
    IconTile(
        modifier,
        size = size.tile,
        shape = if (size == BankTileSize.Card) QsTheme.shapes.control else RoundedCornerShape(size.radius),
        background = Color(logo.tileArgb),
        border = if (logo.hairline) QsTheme.colors.hairline else null,
    ) {
        Image(bitmap, contentDescription = null, modifier = Modifier.size(size.logo), contentScale = ContentScale.Fit)
    }
}
