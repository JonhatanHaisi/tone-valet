package com.gp5editor.protocol

/**
 * CRC-8, polinômio 0x07, init 0 (CRC-8/SMBUS).
 *
 * Usado no framing SysEx (§6.2 da SPEC) e no CRC do arquivo .prst.
 * Reimplementado a partir da descrição do protocolo; vetor de teste:
 * crc8("123456789") == 0xF4.
 */
object Crc8 {
    fun compute(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
        var c = 0
        val end = offset + length
        for (i in offset until end) {
            c = c xor (data[i].toInt() and 0xFF)
            repeat(8) {
                c = if (c and 0x80 != 0) ((c shl 1) xor 0x07) and 0xFF else (c shl 1) and 0xFF
            }
        }
        return c
    }

    fun compute(vararg bytes: Int): Int =
        compute(ByteArray(bytes.size) { bytes[it].toByte() })
}
