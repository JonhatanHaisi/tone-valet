package com.gp5editor

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import com.gp5editor.ui.Gp5App
import com.gp5editor.ui.Gp5ViewModel

/**
 * Tone Valet — editor Android pt-BR para pedaleira multi-efeitos.
 *
 * O idioma do app é pt-BR por escolha do usuário e nunca segue o idioma do
 * pedal (o problema do app oficial, que muda para chinês quando o pedal é
 * chinês — SPEC §7).
 *
 * Tema escuro com âmbar, seguindo a imagem de referência da tela inicial
 * aprovada pelo usuário em 2026-12-21 (docs/referencia-tela-inicial.webp).
 */
private val ToneValetColors = darkColorScheme(
    primary = Color(0xFFFFB340),
    onPrimary = Color(0xFF1A1206),
    primaryContainer = Color(0xFF3A2A12),
    onPrimaryContainer = Color(0xFFFFE3B3),
    secondary = Color(0xFFFFB340),
    background = Color(0xFF121212),
    onBackground = Color(0xFFF5F5F5),
    surface = Color(0xFF1C1C1E),
    onSurface = Color(0xFFF5F5F5),
    surfaceVariant = Color(0xFF26262A),
    onSurfaceVariant = Color(0xFFB8B8BE),
    outline = Color(0xFF3A3A40),
)

class MainActivity : ComponentActivity() {
    private val viewModel: Gp5ViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = ToneValetColors) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Gp5App(viewModel)
                }
            }
        }
    }
}
