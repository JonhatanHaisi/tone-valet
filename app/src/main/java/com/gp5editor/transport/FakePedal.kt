package com.gp5editor.transport

import com.gp5editor.protocol.Gp5Protocol
import com.gp5editor.protocol.MidiLink
import com.gp5editor.protocol.Preset
import com.gp5editor.protocol.SysexFraming
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Pedal GP-5 simulado em memória — implementa o protocolo SysEx (§6.3) sobre
 * [MidiLink], sem hardware.
 *
 * Usado pelo modo demonstração do app e pelos testes de unidade. Não afirma
 * nada sobre o hardware real: o comportamento do pedal de verdade ainda
 * precisa ser validado ao vivo (ver README.md).
 *
 * Responde a: lista de presets (12 40), ler preset (12 4F), buffer de edição
 * (12 41), preset atual (12 43), edições não salvas (12 45), constante de
 * firmware (12 1A), globais (12 10) e aos comandos de escrita ao vivo
 * (11 43/44/46/47/48/49/4C/4F/42). Comandos proibidos são recusados.
 */
class FakePedalLink : MidiLink {
    private val incoming = ArrayBlockingQueue<ByteArray>(256)
    private val presets: Array<Preset> = Array(Preset.PRESETS) { n ->
        // Nomes no fio são ASCII (0x20..0x7E) — o cleanName do encodeWire
        // descarta acentos, como no protocolo real.
        if (n < 50) Preset.blank("Fabrica ${Preset.label(n)}") else Preset.blank()
    }
    private var current = 0
    private var editBuffer: Preset = presets[0]
    private var unsaved = false

    /** Pacotes recebidos do último quadro incompleto, por total esperado. */
    private val pending = mutableMapOf<Int, MutableList<ByteArray>>()
    private val pendingTotal = mutableMapOf<Int, Int>()

    override fun send(bytes: ByteArray) {
        val packet = SysexFraming.parsePacket(bytes) ?: return
        if (!packet.crcOk) return // quadro danificado: o pedal real descartaria
        if (packet.index < packet.total - 1) {
            // Quadro intermediário: ACK "continue" (status 0).
            enqueueAck(0)
            pending.getOrPut(packet.total) { mutableListOf() }.add(packet.payload)
            pendingTotal[packet.total] = packet.total
            return
        }
        val parts = pending.remove(packet.total) ?: mutableListOf()
        parts.add(packet.payload)
        val msg = parts.fold(ByteArray(0)) { acc, p -> acc + p }
        handleMessage(msg)
    }

    private fun enqueueAck(status: Int) {
        val payload = byteArrayOf(0x14, 0x08, status.toByte())
        incoming.offer(SysexFraming.buildPacket(1, 0, payload))
    }

    private fun enqueueReply(payload: ByteArray) {
        for (frame in SysexFraming.buildMessage(payload)) incoming.offer(frame)
    }

    private fun handleMessage(msg: ByteArray) {
        if (msg.isEmpty()) return
        when (msg[0].toInt() and 0xFF) {
            0x11 -> handleCommand(msg)
            0x12 -> handleRequest(msg)
        }
    }

    private fun handleCommand(msg: ByteArray) {
        val fn = msg[1].toInt() and 0xFF
        if (fn in Gp5Protocol.FORBIDDEN_SET_COMMANDS) {
            enqueueAck(1) // recusado
            return
        }
        val dv = ByteBuffer.wrap(msg).order(ByteOrder.LITTLE_ENDIAN)
        fun u16(off: Int) = dv.getShort(off).toInt() and 0xFFFF
        fun u32(off: Int) = dv.getInt(off)
        when (fn) {
            0x4F -> { // escrever preset inteiro
                val n = u16(2)
                if (n !in 0 until Preset.PRESETS) { enqueueAck(2); return }
                runCatching { Preset.decodeWire(msg) }.onSuccess {
                    presets[n] = it
                    editBuffer = it
                    unsaved = false
                    enqueueAck(0)
                }.onFailure { enqueueAck(2) }
            }
            0x43 -> { // selecionar preset
                val n = u16(2)
                if (n !in 0 until Preset.PRESETS) { enqueueAck(2); return }
                current = n
                editBuffer = presets[n]
                unsaved = false
                enqueueAck(0)
            }
            0x48 -> { // definir parâmetro (ao vivo)
                val block = u32(2)
                val slot = u32(6)
                val value = dv.getFloat(10)
                if (block in 0 until 10 && slot in 0 until 8) {
                    editBuffer = editBuffer.withParam(block, slot, value)
                    unsaved = true
                    enqueueAck(0)
                } else enqueueAck(2)
            }
            0x47 -> { // definir modelo (ao vivo)
                val block = u32(2)
                val fxid = u32(10)
                if (block in 0 until 10) {
                    editBuffer = editBuffer.withModel(block, fxid)
                    unsaved = true
                    enqueueAck(0)
                } else enqueueAck(2)
            }
            0x49 -> { // ligar/desligar bloco (ao vivo)
                val block = msg[2].toInt() and 0xFF
                val on = u32(6) != 0
                if (block in 0 until 10) {
                    editBuffer = editBuffer.withBlockOn(block, on)
                    unsaved = true
                    enqueueAck(0)
                } else enqueueAck(2)
            }
            0x44 -> { // ordem dos módulos (ao vivo)
                val order = msg.copyOfRange(2, 12).map { it.toInt() and 0xFF }
                if (order.sorted() == (0 until 10).toList()) {
                    editBuffer = editBuffer.copy(order = order)
                    unsaved = true
                    enqueueAck(0)
                } else enqueueAck(2)
            }
            0x42 -> { // volume do patch (ao vivo)
                val v = msg[6].toInt() and 0xFF
                editBuffer = editBuffer.copy(volume = v.coerceIn(0, 100))
                unsaved = true
                enqueueAck(0)
            }
            0x4C -> { // renomear
                val n = u32(2)
                if (n !in 0 until Preset.PRESETS) { enqueueAck(2); return }
                val name = msg.copyOfRange(6, 17).takeWhile { it != 0.toByte() }
                    .map { (it.toInt() and 0xFF).toChar() }.joinToString("")
                presets[n] = presets[n].copy(name = name)
                enqueueAck(0)
            }
            0x46 -> { // resetar preset
                val n = u16(2)
                if (n !in 0 until Preset.PRESETS) { enqueueAck(2); return }
                presets[n] = Preset.blank()
                enqueueAck(0)
            }
            else -> enqueueAck(0)
        }
    }

    private fun handleRequest(msg: ByteArray) {
        val fn = msg[1].toInt() and 0xFF
        val dv = ByteBuffer.wrap(msg).order(ByteOrder.LITTLE_ENDIAN)
        fun u16(off: Int) = dv.getShort(off).toInt() and 0xFFFF
        when (fn) {
            0x40 -> { // lista de presets: 100 x 20 bytes
                val out = ByteArray(2 + Preset.PRESETS * 20)
                out[0] = 0x12; out[1] = 0x40
                val odv = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
                presets.forEachIndexed { n, p ->
                    val o = 2 + n * 20
                    odv.putInt(o, n)
                    p.name.take(11).toByteArray(Charsets.ISO_8859_1).copyInto(out, o + 4)
                }
                enqueueReply(out)
            }
            0x4F -> { // ler preset: a resposta começa com 0x12 (não 0x11, que é a escrita)
                val n = u16(2)
                if (n !in 0 until Preset.PRESETS) return
                val wire = Preset.encodeWire(presets[n], n)
                wire[0] = 0x12
                enqueueReply(wire)
            }
            0x41 -> { // buffer de edição: mensagem sem o cabeçalho de nome
                val wire = Preset.encodeWire(editBuffer, current)
                val body = wire.copyOfRange(0x16, Preset.WIRE_SIZE)
                enqueueReply(byteArrayOf(0x12, 0x41) + body)
            }
            0x43 -> enqueueReply(byteArrayOf(0x12, 0x43, (current and 0xFF).toByte(), ((current ushr 8) and 0xFF).toByte()))
            0x45 -> enqueueReply(byteArrayOf(0x12, 0x45, if (unsaved) 1 else 0))
            0x1A -> { // constante de firmware V1.0.6
                val c = Gp5Protocol.FIRMWARE_V106
                enqueueReply(
                    byteArrayOf(
                        0x12, 0x1A,
                        (c and 0xFF).toByte(), ((c ushr 8) and 0xFF).toByte(),
                        ((c ushr 16) and 0xFF).toByte(), ((c ushr 24) and 0xFF).toByte(),
                    ),
                )
            }
            0x10 -> enqueueReply(byteArrayOf(0x12, 0x10))
        }
    }

    override fun receive(timeoutMs: Long): ByteArray? =
        incoming.poll(timeoutMs, TimeUnit.MILLISECONDS)

    override fun flush() {
        incoming.clear()
        pending.clear()
        pendingTotal.clear()
    }

    /** Estado interno, só para os testes. */
    fun presetAt(n: Int): Preset = presets[n]
    fun currentPreset(): Int = current
}
