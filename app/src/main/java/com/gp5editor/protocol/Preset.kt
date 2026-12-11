package com.gp5editor.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Preset do GP-5 (§6.5 da SPEC).
 *
 * Três representações do mesmo preset — não confundir:
 * - mensagem no fio: 488 bytes (0x1E8) = prefixo de 22 bytes + corpo de 466 bytes;
 * - arquivo .prst: 507 bytes = cabeçalho de arquivo de 41 bytes + corpo de 466 bytes;
 * - registro em flash: 475 bytes (0x1DB).
 *
 * Layout da mensagem no fio (offsets no buffer de 488 bytes):
 * nome latin1 em 0x06 (10 caracteres); version u32 em 0x1E; volume u32 em 0x46;
 * tempo u32 em 0x4E; mask u32 em 0x5A; order 10 bytes em 0x62;
 * models 10 x u32 LE em 0x70; params 10x8 float32 LE em 0x9C;
 * groupA u32 em 0x1E0; groupB u32 em 0x1E4.
 */
data class Preset(
    val name: String,
    val volume: Int, // 0..100
    val tempo: Int, // BPM, 40..260
    val mask: Int, // bit k = bloco k ligado
    val order: List<Int>, // permutação de 0..9 (ordem da cadeia)
    val models: List<Int>, // fxid por bloco (10)
    val params: List<List<Float>>, // 10 blocos x 8 params (float32)
    val groupA: Int = 7,
    val groupB: Int = 7,
) {
    fun isBlockOn(block: Int): Boolean = mask and (1 shl block) != 0
    fun withBlockOn(block: Int, on: Boolean): Preset {
        val newMask = if (on) mask or (1 shl block) else mask and (1 shl block).inv()
        return copy(mask = newMask)
    }

    fun withParam(block: Int, slot: Int, value: Float): Preset {
        val newParams = params.mapIndexed { b, row ->
            if (b == block) row.mapIndexed { k, v -> if (k == slot) value else v } else row
        }
        return copy(params = newParams)
    }

    fun withModel(block: Int, fxid: Int): Preset =
        copy(models = models.mapIndexed { i, v -> if (i == block) fxid else v })

    /** Problemas que impedem escrever este preset no pedal (lista vazia = ok). */
    fun problems(): List<String> {
        val out = mutableListOf<String>()
        if (order.size != BLOCKS || order.sorted() != (0 until BLOCKS).toList()) {
            out += "a ordem dos blocos não é uma permutação de 0..9"
        }
        if (models.size != BLOCKS) out += "o preset não tem 10 blocos"
        if (params.size != BLOCKS || params.any { it.size != PARAMS_PER_BLOCK || it.any { v -> !v.isFinite() } }) {
            out += "os valores dos parâmetros estão danificados"
        }
        if (volume !in 0..100) out += "o volume está fora de 0..100"
        if (mask ushr BLOCKS != 0) out += "a máscara liga blocos que não existem"
        if (tempo !in 40..260) out += "o BPM está fora de 40..260"
        return out
    }

    companion object {
        const val BLOCKS = 10
        const val PARAMS_PER_BLOCK = 8
        const val PRESETS = 100
        const val WIRE_SIZE = 488
        const val PRST_SIZE = 507
        const val NAME_WIRE_LEN = 10
        const val NAME_FILE_LEN = 16

        /** Como o pedal mostra o número do preset: 00..99. */
        fun label(n: Int): String = n.toString().padStart(2, '0')

        fun cleanName(s: String): String =
            s.filter { it.code in 0x20..0x7E }.take(NAME_WIRE_LEN)

        private fun ByteBuffer.u32(off: Int): Int = getInt(off)
        private fun ByteBuffer.u16(off: Int): Int = getShort(off).toInt() and 0xFFFF

        /** Decodifica uma mensagem de preset de 488 bytes vinda do pedal. */
        fun decodeWire(msg: ByteArray): Preset {
            require(msg.size >= WIRE_SIZE) { "preset do pedal incompleto: ${msg.size} bytes" }
            val dv = ByteBuffer.wrap(msg).order(ByteOrder.LITTLE_ENDIAN)
            val heads = listOf(0x16 to 0x00FF, 0x2A to 0x0000, 0x3E to 0x0001, 0x52 to 0x0002, 0x1DC to 0x0003)
            for ((off, id) in heads) {
                require(dv.u16(off) == id) { "preset em layout desconhecido (head 0x${off.toString(16)})" }
            }
            val items = listOf(0x42 to 0x2001, 0x4A to 0x2002, 0x56 to 0x3001, 0x5E to 0x3002, 0x6C to 0x3003, 0x98 to 0x3004)
            for ((off, id) in items) {
                require(dv.u16(off) == id) { "preset em layout desconhecido (item 0x${off.toString(16)})" }
            }
            val nameBytes = msg.copyOfRange(6, 17)
            val name = nameBytes.takeWhile { it != 0.toByte() }
                .map { (it.toInt() and 0xFF).toChar() }.joinToString("")
            return Preset(
                name = name,
                volume = dv.u32(0x46) and 0xFF,
                tempo = dv.u32(0x4E) and 0xFFFF,
                mask = dv.u32(0x5A),
                order = msg.copyOfRange(0x62, 0x62 + 10).map { it.toInt() and 0xFF },
                models = (0 until BLOCKS).map { dv.u32(0x70 + 4 * it) },
                params = (0 until BLOCKS).map { b ->
                    (0 until PARAMS_PER_BLOCK).map { k -> dv.getFloat(0x9C + (b * PARAMS_PER_BLOCK + k) * 4) }
                },
                groupA = dv.u32(0x1E0),
                groupB = dv.u32(0x1E4),
            )
        }

        /** Codifica o preset como a mensagem 11 4F de 488 bytes que escreve o preset `n`. */
        fun encodeWire(p: Preset, n: Int): ByteArray {
            require(n in 0 until PRESETS) { "não existe preset $n" }
            val bad = p.problems()
            require(bad.isEmpty()) { "preset inválido: ${bad.joinToString("; ")}" }
            val m = ByteArray(WIRE_SIZE)
            val dv = ByteBuffer.wrap(m).order(ByteOrder.LITTLE_ENDIAN)
            fun w16(off: Int, v: Int) = dv.putShort(off, v.toShort())
            fun w32(off: Int, v: Int) = dv.putInt(off, v)
            fun item(off: Int, id: Int, size: Int) { w16(off, id); w16(off + 2, size) }
            m[0] = 0x11; m[1] = 0x4F
            w16(2, n)
            cleanName(p.name).toByteArray(Charsets.ISO_8859_1).copyInto(m, 6)
            w16(0x16, 0x00FF); w16(0x18, 0x10)
            item(0x1A, 0x0001, 4); w32(0x1E, 1)
            item(0x22, 0x0002, 4); w32(0x26, 0x514D450A)
            w16(0x2A, 0x0000); w16(0x2C, 0x10)
            item(0x2E, 0x1001, 4); w32(0x32, BLOCKS)
            item(0x36, 0x1002, 4); w32(0x3A, PARAMS_PER_BLOCK)
            w16(0x3E, 0x0001); w16(0x40, 0x10)
            item(0x42, 0x2001, 4); w32(0x46, p.volume)
            item(0x4A, 0x2002, 4); w32(0x4E, p.tempo and 0xFFFF)
            w16(0x52, 0x0002); w16(0x54, 0x186)
            item(0x56, 0x3001, 4); w32(0x5A, p.mask)
            item(0x5E, 0x3002, 10); p.order.forEachIndexed { i, v -> m[0x62 + i] = v.toByte() }
            item(0x6C, 0x3003, 0x28); p.models.forEachIndexed { i, v -> w32(0x70 + 4 * i, v) }
            item(0x98, 0x3004, 0x140)
            p.params.forEachIndexed { b, row ->
                row.forEachIndexed { k, v -> dv.putFloat(0x9C + (b * PARAMS_PER_BLOCK + k) * 4, v) }
            }
            w16(0x1DC, 0x0003); w16(0x1DE, 8)
            w32(0x1E0, p.groupA); w32(0x1E4, p.groupB)
            return m
        }

        // ---- arquivo .prst (507 bytes) ----
        // Cabeçalho de 20 bytes "GP-5\0...\0\x01\0"; CRC-8 em 0x14 sobre os bytes
        // a partir de 0x15; FF FF FF FF em 0x15; nome latin1 de 16 bytes em 0x19;
        // corpo TLV de 466 bytes a partir de 0x29.
        private val PRST_HEADER = byteArrayOf(
            0x47, 0x50, 0x2D, 0x35, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0x01, 0,
        )
        private const val PRST_CRC_OFF = 0x14
        private const val PRST_NAME_OFF = 0x19
        private const val PRST_BODY_OFF = 0x29
        private val TLV_00FF_PAYLOAD = byteArrayOf(
            0x01, 0x00, 0x04, 0x00, 0x01, 0x00, 0x00, 0x00,
            0x02, 0x00, 0x04, 0x00, 0x0A, 0x45, 0x4D, 0x51,
        )
        private val TLV_0000_PAYLOAD = byteArrayOf(
            0x01, 0x10, 0x04, 0x00, 0x0A, 0x00, 0x00, 0x00,
            0x02, 0x10, 0x04, 0x00, 0x08, 0x00, 0x00, 0x00,
        )

        private fun tlv(tag: Int, payload: ByteArray): ByteArray {
            val out = ByteArray(4 + payload.size)
            val dv = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
            dv.putShort(0, tag.toShort())
            dv.putShort(2, payload.size.toShort())
            payload.copyInto(out, 4)
            return out
        }

        private fun tonePayload(p: Preset): ByteArray {
            val out = ByteArray(390)
            val dv = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
            out[0] = 0x01; out[1] = 0x30; out[2] = 0x04; out[3] = 0x00
            dv.putInt(4, p.mask)
            out[8] = 0x02; out[9] = 0x30; out[10] = 0x0A; out[11] = 0x00
            p.order.forEachIndexed { i, v -> out[12 + i] = v.toByte() }
            out[22] = 0x03; out[23] = 0x30; out[24] = 0x28; out[25] = 0x00
            p.models.forEachIndexed { i, v -> dv.putInt(26 + 4 * i, v) }
            out[66] = 0x04; out[67] = 0x30; out[68] = 0x40; out[69] = 0x01
            p.params.flatten().forEachIndexed { i, v -> dv.putFloat(70 + 4 * i, v) }
            return out
        }

        /** Codifica o preset como arquivo .prst de 507 bytes. */
        fun encodePrst(p: Preset, footswitch1Mask: Int = 0, footswitch2Mask: Int = 0): ByteArray {
            val bad = p.problems()
            require(bad.isEmpty()) { "preset inválido: ${bad.joinToString("; ")}" }
            val settings = ByteArray(16)
            val sdv = ByteBuffer.wrap(settings).order(ByteOrder.LITTLE_ENDIAN)
            settings[0] = 0x01; settings[1] = 0x20; settings[2] = 0x04; settings[3] = 0x00
            sdv.putInt(4, p.volume)
            settings[8] = 0x02; settings[9] = 0x20; settings[10] = 0x04; settings[11] = 0x00
            sdv.putInt(12, p.tempo)
            val fs = ByteArray(8)
            ByteBuffer.wrap(fs).order(ByteOrder.LITTLE_ENDIAN).apply {
                putInt(0, footswitch1Mask)
                putInt(4, footswitch2Mask)
            }
            val body = tlv(0x00FF, TLV_00FF_PAYLOAD) + tlv(0x0000, TLV_0000_PAYLOAD) +
                tlv(0x0001, settings) + tlv(0x0002, tonePayload(p)) + tlv(0x0003, fs)
            require(body.size == 466) { "corpo .prst com tamanho errado: ${body.size}" }
            val out = ByteArray(PRST_SIZE)
            PRST_HEADER.copyInto(out, 0)
            out[0x15] = 0xFF.toByte(); out[0x16] = 0xFF.toByte()
            out[0x17] = 0xFF.toByte(); out[0x18] = 0xFF.toByte()
            val nameBytes = p.name.filter { it.code in 0x20..0x7E }.take(NAME_FILE_LEN)
                .toByteArray(Charsets.ISO_8859_1)
            nameBytes.copyInto(out, PRST_NAME_OFF)
            body.copyInto(out, PRST_BODY_OFF)
            out[PRST_CRC_OFF] = Crc8.compute(out, PRST_CRC_OFF + 1, out.size - PRST_CRC_OFF - 1).toByte()
            return out
        }

        /** Decodifica um arquivo .prst de 507 bytes. Lança exceção se inválido. */
        fun decodePrst(bytes: ByteArray): Preset {
            require(bytes.size == PRST_SIZE) { ".prst deve ter 507 bytes, tem ${bytes.size}" }
            require(bytes.copyOfRange(0, 4).contentEquals(byteArrayOf(0x47, 0x50, 0x2D, 0x35))) {
                ".prst não começa com GP-5"
            }
            val crcOk = (bytes[PRST_CRC_OFF].toInt() and 0xFF) ==
                Crc8.compute(bytes, PRST_CRC_OFF + 1, bytes.size - PRST_CRC_OFF - 1)
            require(crcOk) { ".prst com CRC inválido" }
            val name = bytes.copyOfRange(PRST_NAME_OFF, PRST_NAME_OFF + NAME_FILE_LEN)
                .takeWhile { it != 0.toByte() }.map { (it.toInt() and 0xFF).toChar() }.joinToString("")
            // Anda pela cadeia TLV e extrai settings (0x0001) e tone (0x0002).
            var volume = 50
            var tempo = 120
            var tone: ByteArray? = null
            var fs1 = 0
            var fs2 = 0
            var off = PRST_BODY_OFF
            val dv = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            while (off + 4 <= bytes.size) {
                val tag = dv.getShort(off).toInt() and 0xFFFF
                val len = dv.getShort(off + 2).toInt() and 0xFFFF
                require(off + 4 + len <= bytes.size) { "TLV 0x${tag.toString(16)} passa do fim do arquivo" }
                when (tag) {
                    0x0001 -> {
                        var i = off + 4
                        while (i + 4 <= off + 4 + len) {
                            val id = bytes[i].toInt() and 0xFF
                            val size = bytes[i + 2].toInt() and 0xFF
                            if (size == 4) {
                                val v = dv.getInt(i + 4)
                                if (id == 1) volume = v
                                if (id == 2) tempo = v
                            }
                            i += 4 + size
                        }
                    }
                    0x0002 -> tone = bytes.copyOfRange(off + 4, off + 4 + len)
                    0x0003 -> {
                        fs1 = dv.getInt(off + 4)
                        fs2 = dv.getInt(off + 8)
                    }
                }
                off += 4 + len
            }
            requireNotNull(tone) { ".prst sem bloco de tom (0x0002)" }
            require(tone.size == 390) { "bloco de tom com ${tone.size} bytes, esperado 390" }
            val tdv = ByteBuffer.wrap(tone).order(ByteOrder.LITTLE_ENDIAN)
            val mask = tdv.getInt(4)
            val order = tone.copyOfRange(12, 22).map { it.toInt() and 0xFF }
            val models = (0 until BLOCKS).map { tdv.getInt(26 + 4 * it) }
            val params = (0 until BLOCKS).map { b ->
                (0 until PARAMS_PER_BLOCK).map { k -> tdv.getFloat(70 + (b * PARAMS_PER_BLOCK + k) * 4) }
            }
            return Preset(name, volume, tempo, mask, order, models, params)
            // groupA/groupB não vivem no .prst; ficam com o padrão 7.
        }

        /** Preset em branco (o que o pedal tem num slot limpo). */
        fun blank(name: String = "GP-5"): Preset = Preset(
            name = name,
            volume = 50,
            tempo = 120,
            mask = 0,
            order = listOf(0, 1, 2, 9, 3, 4, 5, 6, 7, 8),
            models = listOf(0x1b, 0, 0x03000000, 0x07000001, 0x0A000001, 0x01000035, 0x04000000, 0x0B000000, 0x0C00000B, 0x0F000000),
            params = listOf(
                listOf(20f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
                listOf(20f, 50f, 0f, 0f, 0f, 0f, 0f, 0f),
                listOf(40f, 70f, 50f, 0f, 0f, 0f, 0f, 0f),
                listOf(30f, 50f, 50f, 0f, 0f, 0f, 0f, 0f),
                listOf(50f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
                listOf(0f, 0f, 0f, 0f, 0f, 50f, 0f, 0f),
                listOf(50f, 0.5f, 50f, 0f, 0f, 0f, 0f, 0f),
                listOf(20f, 500f, 30f, 0f, 0f, 0f, 0f, 0f),
                listOf(30f, 0f, 50f, 0f, 0f, 0f, 0f, 0f),
                listOf(50f, 50f, 50f, 50f, 50f, 0f, 0f, 0f),
            ),
        )
    }
}
