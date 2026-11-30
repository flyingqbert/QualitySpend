package com.qualityspend.app.snapshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.qualityspend.app.ui.designsystem.theme.QsTheme

/** A feature sheet (rendered with `asSheet = false`) pinned to the bottom over the scrim, like the real sheet. */
@Composable
fun SheetFrame(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().background(QsTheme.colors.scrim)) {
        Column(Modifier.weight(1f, fill = false).fillMaxSize()) {}
        content()
    }
}
