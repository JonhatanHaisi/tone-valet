package com.gp5editor.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import com.gp5editor.protocol.Effect

/**
 * Ilustração estilizada de amp/pedal desenhada em Canvas — sem foto de produto
 * e sem logo de marca. O desenho é genérico (combo, cabeçote, stack) e a cor
 * vem de [ampArtColor]; o texto ao lado identifica o original modelado.
 */
@Composable
fun AmpArt(effect: Effect, modifier: Modifier = Modifier) {
    val style = ampArtStyle(effect)
    val base = Color(ampArtColor(effect))
    Canvas(modifier = modifier.size(96.dp, 72.dp)) {
        when (style) {
            AmpArtStyle.COMBO_TWEED -> drawCombo(base, tweed = true)
            AmpArtStyle.COMBO_BLACKFACE -> drawCombo(Color(0xFF1C1C1E), tweed = false)
            AmpArtStyle.COMBO_VOX -> drawComboVox(base)
            AmpArtStyle.HEAD -> drawHead(base)
            AmpArtStyle.STACK -> drawStack(base)
            AmpArtStyle.BASS_HEAD -> drawHead(Color(0xFF2C3E50))
            AmpArtStyle.ACOUSTIC -> drawPedalBox(base)
            AmpArtStyle.PEDAL -> drawPedalBox(base)
        }
    }
}

private fun DrawScope.drawCombo(color: Color, tweed: Boolean) {
    val w = size.width
    val h = size.height
    // corpo do combo
    drawRoundRect(color, Offset(w * 0.08f, h * 0.18f), Size(w * 0.84f, h * 0.72f), CornerRadius(8f, 8f))
    // grade do falante
    drawRoundRect(
        Color(0xFF2B2B2B), Offset(w * 0.12f, h * 0.42f), Size(w * 0.76f, h * 0.42f),
        CornerRadius(6f, 6f),
    )
    drawCircle(Color(0xFF555555), radius = h * 0.16f, center = Offset(w * 0.5f, h * 0.63f))
    // painel de controles
    drawRoundRect(Color(0xFFE8E8E8), Offset(w * 0.12f, h * 0.22f), Size(w * 0.76f, h * 0.14f), CornerRadius(4f, 4f))
    repeat(4) { i ->
        drawCircle(Color.DarkGray, radius = 3f, center = Offset(w * (0.2f + i * 0.2f), h * 0.29f))
    }
    if (tweed) {
        // linhas do tecido tweed
        for (i in 0..6) {
            drawLine(Color(0xFF8A6D3B), Offset(w * 0.12f, h * (0.45f + i * 0.05f)), Offset(w * 0.88f, h * (0.45f + i * 0.05f)), strokeWidth = 1f)
        }
    }
}

private fun DrawScope.drawComboVox(color: Color) {
    drawCombo(color, tweed = false)
    // losangos da grade VOX (estilizados)
    val w = size.width
    val h = size.height
    for (i in 0..3) {
        drawLine(Color(0xFFD4AF37), Offset(w * (0.2f + i * 0.18f), h * 0.5f), Offset(w * (0.28f + i * 0.18f), h * 0.58f), strokeWidth = 2f)
        drawLine(Color(0xFFD4AF37), Offset(w * (0.28f + i * 0.18f), h * 0.5f), Offset(w * (0.2f + i * 0.18f), h * 0.58f), strokeWidth = 2f)
    }
}

private fun DrawScope.drawHead(color: Color) {
    val w = size.width
    val h = size.height
    // caixa 4x12
    drawRoundRect(Color(0xFF222222), Offset(w * 0.08f, h * 0.5f), Size(w * 0.84f, h * 0.42f), CornerRadius(6f, 6f))
    for (cx in listOf(0.28f, 0.72f)) {
        drawCircle(Color(0xFF444444), radius = h * 0.15f, center = Offset(w * cx, h * 0.71f))
    }
    // cabeçote
    drawRoundRect(color, Offset(w * 0.14f, h * 0.14f), Size(w * 0.72f, h * 0.3f), CornerRadius(6f, 6f))
    drawRoundRect(Color(0xFFE8E8E8), Offset(w * 0.18f, h * 0.18f), Size(w * 0.64f, h * 0.1f), CornerRadius(3f, 3f))
    repeat(5) { i ->
        drawCircle(Color.DarkGray, radius = 3f, center = Offset(w * (0.26f + i * 0.13f), h * 0.36f))
    }
}

private fun DrawScope.drawStack(color: Color) {
    drawHead(color)
    val w = size.width
    val h = size.height
    drawRoundRect(Color(0xFF222222), Offset(w * 0.08f, h * 0.06f), Size(w * 0.84f, h * 0.1f), CornerRadius(4f, 4f))
}

private fun DrawScope.drawPedalBox(color: Color) {
    val w = size.width
    val h = size.height
    drawRoundRect(color, Offset(w * 0.3f, h * 0.14f), Size(w * 0.4f, h * 0.72f), CornerRadius(8f, 8f))
    drawCircle(Color.White, radius = h * 0.07f, center = Offset(w * 0.5f, h * 0.3f))
    drawCircle(Color.White, radius = h * 0.07f, center = Offset(w * 0.38f, h * 0.3f))
    drawCircle(Color.White, radius = h * 0.07f, center = Offset(w * 0.62f, h * 0.3f))
    drawRoundRect(Color(0xFFDDDDDD), Offset(w * 0.36f, h * 0.5f), Size(w * 0.28f, h * 0.22f), CornerRadius(4f, 4f))
}
