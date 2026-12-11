package com.gp5editor

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import com.gp5editor.ui.Gp5App
import com.gp5editor.ui.Gp5ViewModel

/**
 * GP-5 Editor — app Android pt-BR para o Valeton GP-5 (firmware original V1.0.6).
 *
 * O idioma do app é pt-BR por escolha do usuário e nunca segue o idioma do
 * pedal (o problema do app oficial, que muda para chinês quando o pedal é
 * chinês — SPEC §7).
 */
class MainActivity : ComponentActivity() {
    private val viewModel: Gp5ViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface {
                    Gp5App(viewModel)
                }
            }
        }
    }
}
