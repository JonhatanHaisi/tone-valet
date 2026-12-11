package com.gp5editor.data

import com.gp5editor.protocol.Gp5Protocol
import com.gp5editor.protocol.MidiLink
import com.gp5editor.protocol.Preset
import java.io.File

/**
 * Backup e restauração de presets.
 *
 * Regra de segurança da v1: antes da primeira escrita no pedal, o app faz
 * backup dos 100 presets (lê cada um e salva como .prst). Sem backup
 * confirmado, a tela de edição não libera o botão de salvar no pedal.
 *
 * Nenhum backup pelo Launchpad no PC foi feito ainda (2026-12-11) — o app
 * implementa o próprio backup e não assume que ele exista.
 */
class PresetRepository(private val backupDir: File) {

    init {
        backupDir.mkdirs()
    }

    fun backupFile(n: Int): File = File(backupDir, "preset-${Preset.label(n)}.prst")

    /** Lê os 100 presets do pedal e salva cada um como .prst. */
    fun backupAll(
        link: MidiLink,
        onProgress: (done: Int, total: Int, preset: Int) -> Unit = { _, _, _ -> },
    ): List<File> {
        val files = mutableListOf<File>()
        for (n in 0 until Preset.PRESETS) {
            val preset = Gp5Protocol.readPreset(link, n)
            val file = backupFile(n)
            file.writeBytes(Preset.encodePrst(preset))
            files += file
            onProgress(n + 1, Preset.PRESETS, n)
        }
        File(backupDir, "backup-info.txt").writeText(
            "Backup GP-5 — 100 presets (.prst, firmware V1.0.6)\n" +
                "Feito pelo app GP-5 Editor v1. Guarde estes arquivos: eles restauram o pedal.\n",
        )
        return files
    }

    fun hasBackup(): Boolean =
        (0 until Preset.PRESETS).all { backupFile(it).exists() }

    fun loadBackup(n: Int): Preset = Preset.decodePrst(backupFile(n).readBytes())

    /** Restaura um preset do backup para o pedal (com leitura de volta). */
    fun restore(link: MidiLink, n: Int): Preset {
        val preset = loadBackup(n)
        return Gp5Protocol.writePreset(link, n, preset)
    }

    fun exportPrst(preset: Preset, file: File) {
        file.writeBytes(Preset.encodePrst(preset))
    }

    fun importPrst(file: File): Preset = Preset.decodePrst(file.readBytes())
}
