package com.gp5editor.ui

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp

/**
 * Ilustração da pedaleira com fundo alpha, gerada em 2026-12-21 no estilo
 * da referência aprovada. Os dados ficam isolados em PedalArtData.
 */
@Composable
fun PedalIllustration() {
    val bitmap = remember {
        val bytes = Base64.decode(PedalArtData.base64(), Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
    Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = null,
        modifier = Modifier.fillMaxWidth().height(280.dp),
        contentScale = ContentScale.Fit,
    )
}
