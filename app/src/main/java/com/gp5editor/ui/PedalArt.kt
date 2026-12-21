package com.gp5editor.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.gp5editor.R

/**
 * Ilustração da pedaleira gerada em 2026-12-21 no estilo da referência
 * aprovada, com o fundo forçado para o #121212 exato do app (sem
 * retângulo visível). Arquivo em res/drawable-nodpi/pedal_art.webp,
 * enviado pelo usuário via GitHub (o conector só sobe texto UTF-8).
 */
@Composable
fun PedalIllustration() {
    Image(
        painter = painterResource(R.drawable.pedal_art),
        contentDescription = null,
        modifier = Modifier.fillMaxWidth().height(280.dp),
        contentScale = ContentScale.Fit,
    )
}
