package com.qualityspend.app.ui.designsystem.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.qualityspend.app.ui.designsystem.theme.LightQsColors
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import kotlin.math.floor

/**
 * A QR code for [payload] (a family invite's join link). Always dark modules on a light tile, in the dark theme too:
 * phone scanners expect it, so the tile uses the light palette's surface and ink (a 1px hairline frames it on a dark
 * card). [contentDescription] is what TalkBack reads; the code next to it is the accessible way in.
 */
@Composable
fun QrCodeImage(payload: String, contentDescription: String, modifier: Modifier = Modifier, size: Dp = 200.dp) {
    val modules = remember(payload) { qrModules(payload) }
    val shape = QsTheme.shapes.control
    val ink = LightQsColors.ink
    Box(
        modifier
            .size(size)
            .clip(shape)
            .background(LightQsColors.surface)
            .border(1.dp, QsTheme.colors.hairline, shape)
            // Quiet zone: scanners need light space around the code.
            .padding(16.dp)
            .semantics {
                this.contentDescription = contentDescription
                role = Role.Image
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val n = modules.size
            if (n == 0) return@Canvas
            // Whole pixels per module, centred, so neighbouring modules never leave hairline seams.
            val cell = floor(this.size.minDimension / n)
            val origin = (this.size.minDimension - cell * n) / 2f
            for (y in 0 until n) for (x in 0 until n) {
                if (modules[y][x]) drawRect(ink, Offset(origin + x * cell, origin + y * cell), Size(cell, cell))
            }
        }
    }
}

/** The QR modules for [payload] (row-major, true = dark), without a margin; empty if it can't be encoded. */
internal fun qrModules(payload: String): Array<BooleanArray> = runCatching {
    val m = QRCodeWriter().encode(
        payload, BarcodeFormat.QR_CODE, 0, 0,
        mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M),
    )
    Array(m.height) { y -> BooleanArray(m.width) { x -> m.get(x, y) } }
}.getOrElse { emptyArray() }
