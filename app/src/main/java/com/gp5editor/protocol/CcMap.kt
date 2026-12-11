package com.gp5editor.protocol

/**
 * Mapa MIDI CC do GP-5, canal 1.
 *
 * Fonte: VLTN + teste ao vivo com SendMIDI por USB em 2026-12-11 (ver SPEC §6.6).
 * Resultados ao vivo (pedal com firmware V1.0.6):
 * - CC#0 seleciona o preset direto (valor 0 = preset 00).
 * - CC#22/23 bank down/up de 10 (05 -> 95, 95 -> 05).
 * - CC#29/30 são patch de música/setlist, NÃO de preset
 *   (29: 09 -> 05; 30: 59 -> 09 e 00 -> 09 — pula sempre para o preset da música).
 * - CC#24/25 (patch down/up) NÃO tiveram efeito.
 * - CC#48/52/56 (liga/desliga blocos) NÃO tiveram efeito.
 *
 * Consequência: trocar de preset e ligar/desligar blocos no app vai por SysEx,
 * não por CC. CC só é usado para seleção direta de preset (CC#0) e bank (22/23).
 */
object CcMap {
    const val CHANNEL = 0 // canal MIDI 1 (0-based)
    const val SELECT_PRESET = 0
    const val BANK_DOWN = 22
    const val BANK_UP = 23
    const val PATCH_DOWN_UNCONFIRMED = 24
    const val PATCH_UP_UNCONFIRMED = 25
    const val SONG_DOWN = 29
    const val SONG_UP = 30
    const val TUNER = 58
    const val CTL = 69

    /** Blocos 48..57 (NR, PRE, DST, NS, AMP, CAB, EQ, MOD, DLY, RVB) — sem efeito ao vivo. */
    val BLOCK_TOGGLE_RANGE = 48..57

    /** Mensagem CC de 3 bytes (status, nº, valor). */
    fun ccMessage(controller: Int, value: Int, channel: Int = CHANNEL): ByteArray {
        require(controller in 0..127) { "CC fora de 0..127: $controller" }
        require(value in 0..127) { "valor fora de 0..127: $value" }
        return byteArrayOf((0xB0 or channel).toByte(), controller.toByte(), value.toByte())
    }

    fun selectPreset(n: Int): ByteArray {
        require(n in 0 until Preset.PRESETS) { "não existe preset $n" }
        return ccMessage(SELECT_PRESET, n)
    }
}
