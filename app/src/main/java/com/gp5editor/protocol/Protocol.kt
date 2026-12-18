package com.gp5editor.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Protocolo do GP-5 com firmware original V1.0.6 (§6.3 da SPEC).
 *
 * Reimplementado a partir da descrição do protocolo (SPEC + comportamento
 * documentado pelo OpenGP5 Launchpad, MIT). Não contém código copiado do
 * VLTN (GPL-3.0) nem da Valeton.
 *
 * Regras de segurança (do Launchpad, §5 do protocolo):
 * - uma mensagem por vez; cada quadro, exceto o último, espera o ACK "continue";
 * - escrita de preset reescreve um setor de 4 KB (4 presets): uma por vez,
 *   sempre com leitura de volta;
 * - retry até 4 vezes em caso de NoAnswer, com backoff de 600 ms x tentativa;
 * - NUNCA enviar os comandos proibidos (loader / armazenamento SnapTone-IR /
 *   mover / etc.) — [ForbiddenCommandException] é lançado antes de qualquer envio.
 *
 * O transporte é abstraído por [MidiLink]: o mesmo protocolo roda sobre
 * USB-MIDI e sobre BLE-MIDI (Android MidiManager), que só muda o encapsulamento.
 */
open class Gp5Exception(message: String) : Exception(message)
class NoAnswerException(message: String) : Gp5Exception(message)
class ForbiddenCommandException(message: String) : Gp5Exception(message)

/** Transporte MIDI bruto: envia bytes, recebe um quadro SysEx com timeout. */
interface MidiLink {
    fun send(bytes: ByteArray)
    /** Próximo quadro SysEx recebido, ou null se o timeout estourar. */
    fun receive(timeoutMs: Long): ByteArray?
    fun flush()
    /** Link lento (BLE-MIDI): respostas levam mais tempo; timeouts dobram. */
    val slow: Boolean get() = false
}

object Gp5Protocol {
    const val FIRMWARE_V106 = 0x01010006
    const val ACK_OK = 0

    /** Comandos 0x11 proibidos (risco de brick/corrupção, SPEC §6.3). */
    val FORBIDDEN_SET_COMMANDS: Set<Int> = setOf(
        0x40, 0x6F, 0x60, 0x61, 0x6E, // loader
        0x21, 0x22, 0x23, 0x25, 0x26, 0x27, // armazenamento SnapTone/IR
        0x5A, // mover preset
        0x51, 0x52, 0x53, 0x31,
    )

    fun checkAllowedSetCommand(fn: Int) {
        if (fn in FORBIDDEN_SET_COMMANDS) {
            throw ForbiddenCommandException(
                "comando 0x11 ${fn.toString(16)} proibido (loader/armazenamento) — não enviado",
            )
        }
    }

    private fun isAck(packet: SysexFraming.Packet): Boolean =
        packet.total == 1 && packet.index == 0 && packet.payload.size >= 3 &&
            packet.payload[0] == 0x14.toByte() && packet.payload[1] == 0x08.toByte()

    private fun ackStatus(packet: SysexFraming.Packet): Int? =
        if (isAck(packet)) packet.payload[2].toInt() and 0xFF else null

    private fun recvPacket(link: MidiLink, want: (SysexFraming.Packet) -> Boolean, timeoutMs: Long): SysexFraming.Packet? {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            val raw = link.receive(maxOf(0, end - System.currentTimeMillis())) ?: break
            val p = SysexFraming.parsePacket(raw) ?: continue
            if (!p.crcOk) continue
            if (want(p)) return p
        }
        return null
    }

    /** Envia uma mensagem (qualquer tamanho), quadro a quadro, esperando ACKs. */
    fun sendMessage(link: MidiLink, msg: ByteArray, ackTimeoutMs: Long = 3000) {
        val ackTimeout = if (link.slow) ackTimeoutMs * 2 else ackTimeoutMs
        val frames = SysexFraming.buildMessage(msg)
        link.flush()
        for (i in frames.indices) {
            link.send(frames[i])
            if (i < frames.size - 1) {
                val ack = recvPacket(link, ::isAck, ackTimeout)
                    ?: throw NoAnswerException("o pedal parou de responder no meio da mensagem")
                if (ackStatus(ack) != 0) {
                    throw Gp5Exception("o pedal rejeitou parte da mensagem (quadro danificado)")
                }
            }
        }
    }

    /** Comando 0x11: true quando o pedal confirma com status 0. */
    fun command(link: MidiLink, bytes: ByteArray, timeoutMs: Long = 4000): Boolean {
        require(bytes.isNotEmpty() && bytes[0] == 0x11.toByte()) { "comando deve começar com 0x11" }
        checkAllowedSetCommand(bytes[1].toInt() and 0xFF)
        sendMessage(link, bytes)
        val ack = recvPacket(link, ::isAck, if (link.slow) timeoutMs * 2 else timeoutMs)
            ?: throw NoAnswerException("o pedal não confirmou a mudança")
        return ackStatus(ack) == 0
    }

    /** Consulta 0x12: devolve a mensagem de resposta completa (começando com 0x12). */
    fun request(link: MidiLink, bytes: ByteArray, timeoutMs: Long = 2000): ByteArray {
        require(bytes.isNotEmpty() && bytes[0] == 0x12.toByte()) { "consulta deve começar com 0x12" }
        val timeout = if (link.slow) timeoutMs * 2 else timeoutMs
        val cmd = bytes[1].toInt() and 0xFF
        sendMessage(link, bytes)
        val parts = mutableListOf<ByteArray>()
        var count = 0
        var end = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < end) {
            val p = recvPacket(link, { !isAck(it) }, end - System.currentTimeMillis()) ?: break
            if (p.index == 0) {
                if (p.payload[0] != 0x12.toByte() || (p.payload[1].toInt() and 0xFF) != cmd) {
                    parts.clear(); count = 0; continue
                }
                parts.clear(); count = p.total
            } else if (count == 0 || p.total != count || p.index != parts.size) {
                continue
            }
            parts += p.payload
            // BLE é lento: cada quadro válido renova o prazo, em vez de um
            // prazo único para a mensagem inteira (a lista de presets, com
            // ~106 quadros, já passou perto do limite).
            end = System.currentTimeMillis() + timeout
            if (parts.size == count) {
                val out = ByteArray(parts.sumOf { it.size })
                var o = 0
                for (x in parts) { x.copyInto(out, o); o += x.size }
                return out
            }
        }
        throw NoAnswerException("o pedal não respondeu — está com o firmware V1.0.6 da Valeton?")
    }

    /** Repete a operação em caso de NoAnswer (até 4 tentativas, backoff 600 ms x tentativa). */
    fun <T> retry(link: MidiLink, tries: Int = 4, fn: () -> T): T {
        var k = 1
        while (true) {
            try {
                return fn()
            } catch (e: NoAnswerException) {
                if (k >= tries) throw e
                Thread.sleep(600L * k)
                link.flush()
                k++
            }
        }
    }

    private fun u16le(n: Int): ByteArray = byteArrayOf((n and 0xFF).toByte(), ((n ushr 8) and 0xFF).toByte())
    private fun u32le(n: Int): ByteArray = ByteArray(4) { i -> ((n ushr (8 * i)) and 0xFF).toByte() }

    data class PresetListEntry(val n: Int, val slot: Int, val name: String)

    fun listPresets(link: MidiLink): List<PresetListEntry> {
        val r = retry(link) { request(link, byteArrayOf(0x12, 0x40), 4000) }
        require(r.size >= 2 + Preset.PRESETS * 20) { "lista de presets incompleta" }
        val dv = ByteBuffer.wrap(r).order(ByteOrder.LITTLE_ENDIAN)
        return (0 until Preset.PRESETS).map { n ->
            val o = 2 + n * 20
            val name = r.copyOfRange(o + 4, o + 15).takeWhile { it != 0.toByte() }
                .map { (it.toInt() and 0xFF).toChar() }.joinToString("")
            PresetListEntry(n, dv.getInt(o), name)
        }
    }

    fun readPreset(link: MidiLink, n: Int): Preset {
        require(n in 0 until Preset.PRESETS) { "não existe preset $n" }
        val r = retry(link) { request(link, byteArrayOf(0x12, 0x4F) + u16le(n), 3000) }
        return Preset.decodeWire(r)
    }

    fun readPresetRaw(link: MidiLink, n: Int): ByteArray {
        require(n in 0 until Preset.PRESETS) { "não existe preset $n" }
        val r = request(link, byteArrayOf(0x12, 0x4F) + u16le(n), 3000)
        Preset.decodeWire(r) // valida o layout antes de devolver
        return r.copyOfRange(0, Preset.WIRE_SIZE)
    }

    /** Preset atual com as edições não salvas (12 41). */
    fun readEditBuffer(link: MidiLink): Preset {
        val r = request(link, byteArrayOf(0x12, 0x41), 3000)
        require(r.size >= 2 + Preset.WIRE_SIZE - 0x16) { "preset atual incompleto" }
        val full = ByteArray(Preset.WIRE_SIZE)
        r.copyInto(full, 0x16, 2, 2 + Preset.WIRE_SIZE - 0x16)
        full[0] = 0x12; full[1] = 0x41
        return Preset.decodeWire(full)
    }

    fun currentPreset(link: MidiLink): Int {
        val r = retry(link) { request(link, byteArrayOf(0x12, 0x43)) }
        return (r[2].toInt() and 0xFF) or ((r[3].toInt() and 0xFF) shl 8)
    }

    fun hasUnsavedEdits(link: MidiLink): Boolean {
        val r = retry(link) { request(link, byteArrayOf(0x12, 0x45)) }
        return r[2] == 1.toByte()
    }

    fun firmwareConstant(link: MidiLink): Int {
        val r = retry(link) { request(link, byteArrayOf(0x12, 0x1A)) }
        return (r[2].toInt() and 0xFF) or ((r[3].toInt() and 0xFF) shl 8) or
            ((r[4].toInt() and 0xFF) shl 16) or ((r[5].toInt() and 0xFF) shl 24)
    }

    fun isStockFirmware(link: MidiLink): Boolean = firmwareConstant(link) == FIRMWARE_V106

    /** Escreve um preset inteiro e lê de volta para confirmar. */
    fun writePreset(link: MidiLink, n: Int, p: Preset): Preset {
        require(n in 0 until Preset.PRESETS) { "não existe preset $n" }
        val bad = p.problems()
        require(bad.isEmpty()) { "preset inválido: ${bad.joinToString("; ")}" }
        val ok = retry(link) { command(link, Preset.encodeWire(p, n), 6000) }
        if (!ok) throw Gp5Exception("o pedal recusou salvar o preset ${Preset.label(n)}")
        val back = readPreset(link, n)
        if (!samePreset(back, p)) {
            throw Gp5Exception(
                "o preset ${Preset.label(n)} não voltou como foi escrito — tente escrever de novo",
            )
        }
        return back
    }

    fun samePreset(a: Preset, b: Preset): Boolean {
        if (Preset.cleanName(a.name) != Preset.cleanName(b.name)) return false
        if (a.volume != b.volume || a.tempo != b.tempo || a.mask != b.mask) return false
        if (a.groupA != b.groupA || a.groupB != b.groupB) return false
        if (a.order != b.order || a.models != b.models) return false
        val fa = a.params.map { row -> row.map { it.toFloat() } }
        val fb = b.params.map { row -> row.map { it.toFloat() } }
        return fa == fb
    }

    fun renamePreset(link: MidiLink, n: Int, name: String): Preset {
        require(n in 0 until Preset.PRESETS) { "não existe preset $n" }
        val nm = ByteArray(11)
        Preset.cleanName(name).toByteArray(Charsets.ISO_8859_1).copyInto(nm)
        val ok = retry(link) {
            command(link, byteArrayOf(0x11, 0x4C) + u32le(n) + nm, 6000)
        }
        if (!ok) throw Gp5Exception("o pedal recusou renomear o preset ${Preset.label(n)}")
        val back = readPreset(link, n)
        if (back.name != Preset.cleanName(name)) {
            throw Gp5Exception("o preset ${Preset.label(n)} não aceitou o novo nome")
        }
        return back
    }

    /** Edições ao vivo (só RAM, não salvam no flash) — §4.4 do protocolo. */
    object Live {
        fun select(link: MidiLink, n: Int): Boolean {
            require(n in 0 until Preset.PRESETS) { "não existe preset $n" }
            return command(link, byteArrayOf(0x11, 0x43) + u16le(n))
        }

        fun param(link: MidiLink, block: Int, slot: Int, value: Float): Boolean {
            val f = ByteArray(4)
            ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN).putFloat(0, value)
            return command(
                link,
                byteArrayOf(0x11, 0x48) + u32le(block) + u32le(slot) + f,
            )
        }

        fun model(link: MidiLink, block: Int, fxid: Int): Boolean =
            command(
                link,
                byteArrayOf(0x11, 0x47) + u32le(block) + byteArrayOf(0, 0, 0, 0) + u32le(fxid),
            )

        fun blockOn(link: MidiLink, block: Int, on: Boolean): Boolean =
            command(
                link,
                byteArrayOf(0x11, 0x49, block.toByte(), 0, 0, 0) + u32le(if (on) 1 else 0),
            )

        fun order(link: MidiLink, order: List<Int>): Boolean {
            require(order.size == Preset.BLOCKS) { "ordem precisa de 10 blocos" }
            return command(link, byteArrayOf(0x11, 0x44) + ByteArray(10) { order[it].toByte() })
        }

        fun volume(link: MidiLink, v: Int): Boolean {
            val clamped = v.coerceIn(0, 100)
            return command(link, byteArrayOf(0x11, 0x42, 0x01, 0x20, 0, 0, clamped.toByte()))
        }
    }
}
