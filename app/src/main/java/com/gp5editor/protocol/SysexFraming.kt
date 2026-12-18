package com.gp5editor.protocol

/**
 * Framing SysEx do GP-5 (§6.2 da SPEC, confirmado por OpenGP5 Launchpad e VLTN).
 *
 * - Mensagem SysEx: F0 ... F7.
 * - Cada byte de dados vira dois nibbles (high primeiro) no fio.
 * - Quadro: [crc, total, index, len, ...payload], payload de no máximo 19 bytes.
 * - `total` = nº de quadros; `index` = 0..total-1.
 * - CRC-8 (polinômio 0x07) sobre [0, total, index, len, ...payload].
 * - Classe 0x01 = comando/dados do protocolo; 0xFF = dados de update (nunca usada aqui).
 */
object SysexFraming {
    const val CHUNK = 19
    const val CLASS_CMD = 0x01
    const val CLASS_DATA = 0xFF

    data class Packet(
        val total: Int,
        val index: Int,
        val payload: ByteArray,
        val crcOk: Boolean,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Packet) return false
            return total == other.total && index == other.index &&
                payload.contentEquals(other.payload) && crcOk == other.crcOk
        }

        override fun hashCode(): Int {
            var result = total
            result = 31 * result + index
            result = 31 * result + payload.contentHashCode()
            result = 31 * result + crcOk.hashCode()
            return result
        }
    }

    private fun crcOf(total: Int, index: Int, payload: ByteArray): Int {
        val buf = ByteArray(4 + payload.size)
        buf[0] = 0
        buf[1] = total.toByte()
        buf[2] = index.toByte()
        buf[3] = payload.size.toByte()
        payload.copyInto(buf, 4)
        return Crc8.compute(buf)
    }

    /** Monta um quadro SysEx completo (F0 ... F7) para um pedaço do payload. */
    fun buildPacket(total: Int, index: Int, payload: ByteArray): ByteArray {
        require(total in 1..255) { "total de quadros fora de 1..255: $total" }
        require(index in 0 until total) { "index fora de 0..${total - 1}: $index" }
        require(payload.size <= CHUNK) { "payload maior que $CHUNK bytes: ${payload.size}" }
        val body = ByteArray(4 + payload.size)
        body[0] = crcOf(total, index, payload).toByte()
        body[1] = total.toByte()
        body[2] = index.toByte()
        body[3] = payload.size.toByte()
        payload.copyInto(body, 4)
        val out = ByteArray(2 + body.size * 2)
        out[0] = 0xF0.toByte()
        for (i in body.indices) {
            out[1 + i * 2] = (body[i].toInt() shr 4 and 0x0F).toByte()
            out[2 + i * 2] = (body[i].toInt() and 0x0F).toByte()
        }
        out[out.size - 1] = 0xF7.toByte()
        return out
    }

    /** Divide uma mensagem em quadros SysEx, na ordem. */
    fun buildMessage(payload: ByteArray): List<ByteArray> {
        val total = maxOf(1, (payload.size + CHUNK - 1) / CHUNK)
        require(total <= 255) { "mensagem longa demais para o pedal: ${payload.size} bytes" }
        return (0 until total).map { i ->
            val chunk = payload.copyOfRange(i * CHUNK, minOf(payload.size, (i + 1) * CHUNK))
            buildPacket(total, i, chunk)
        }
    }

    /**
     * Tamanho esperado do quadro no fio SEM o F7 final, a partir do prefixo
     * já recebido; null se ainda não dá para saber.
     *
     * Confirmado ao vivo em 2026-12-17: no BLE-MIDI do Android a resposta do
     * pedal chega sem o F7 (84 bytes = 4 respostas de 21 bytes à consulta de
     * firmware, cujo quadro completo teria 22). Esperar o F7 fazia a resposta
     * ser descartada. Como o cabeçalho traz o tamanho do payload (nibbles nas
     * posições 7 e 8 do fio), dá para reconhecer o quadro completo pelo
     * tamanho e fechar com um F7 sintético.
     */
    fun wireLengthWithoutTerminator(prefix: ByteArray): Int? {
        if (prefix.size < 9 || prefix[0] != 0xF0.toByte()) return null
        val len = ((prefix[7].toInt() and 0x0F) shl 4) or (prefix[8].toInt() and 0x0F)
        // Não limitar a CHUNK (19): esse é o tamanho que NÓS enviamos (buffer
        // de decode do pedal no USB). A resposta do pedal por BLE vem em
        // quadros de 100 bytes de payload (confirmado ao vivo em 2026-12-18:
        // ler preset = 5 quadros, cabeçalho AC 05 03 64); limitar aqui fazia
        // o último quadro nunca fechar. O CRC na decodificação continua
        // barrando quadro corrompido, então não há teto além do byte de len.
        return 1 + 2 * (4 + len)
    }

    /** Decodifica um quadro SysEx; null se não for um quadro bem formado. */
    fun parsePacket(msg: ByteArray): Packet? {
        if (msg.size < 2 || msg[0] != 0xF0.toByte() || msg[msg.size - 1] != 0xF7.toByte()) return null
        if ((msg.size - 2) % 2 != 0) return null
        val decoded = ByteArray((msg.size - 2) / 2)
        for (i in decoded.indices) {
            decoded[i] = (((msg[1 + i * 2].toInt() and 0x0F) shl 4) or (msg[2 + i * 2].toInt() and 0x0F)).toByte()
        }
        if (decoded.size < 4) return null
        val crc = decoded[0].toInt() and 0xFF
        val total = decoded[1].toInt() and 0xFF
        val index = decoded[2].toInt() and 0xFF
        val len = decoded[3].toInt() and 0xFF
        if (4 + len > decoded.size) return null
        val payload = decoded.copyOfRange(4, 4 + len)
        return Packet(total, index, payload, crcOk = crc == crcOf(total, index, payload))
    }
}
