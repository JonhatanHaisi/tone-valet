package com.gp5editor.protocol

import com.gp5editor.transport.FakePedalLink
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Testes do protocolo GP-5 — rodam na JVM, sem pedal e sem Android.
 * O pedal de verdade ainda precisa validar tudo ao vivo (ver README.md).
 */
class ProtocolTest {

    @Test
    fun crc8KnownVector() {
        // CRC-8/SMBUS de "123456789" é 0xF4.
        assertEquals(0xF4, Crc8.compute("123456789".toByteArray()))
        assertEquals(0, Crc8.compute(ByteArray(0)))
    }

    @Test
    fun framingRoundTrip() {
        val payload = ByteArray(488) { (it % 251).toByte() }
        val frames = SysexFraming.buildMessage(payload)
        assertEquals(26, frames.size) // 488 / 19 = 25.7 -> 26 quadros
        val rebuilt = frames.mapIndexed { i, frame ->
            val p = SysexFraming.parsePacket(frame)!!
            assertTrue(p.crcOk)
            assertEquals(26, p.total)
            assertEquals(i, p.index)
            p.payload
        }.fold(ByteArray(0)) { acc, p -> acc + p }
        assertEquals(payload.size, rebuilt.size)
        assertTrue(payload.contentEquals(rebuilt))
    }

    @Test
    fun framingRejectsCorruptCrc() {
        val frame = SysexFraming.buildPacket(1, 0, byteArrayOf(0x12, 0x40))
        val corrupt = frame.copyOf()
        corrupt[3] = (corrupt[3].toInt() xor 0x0F).toByte() // mexe num nibble de dados
        val parsed = SysexFraming.parsePacket(corrupt)
        assertTrue(parsed == null || !parsed.crcOk)
    }

    @Test
    fun framingRejectsNonSysex() {
        assertEquals(null, SysexFraming.parsePacket(byteArrayOf(0x90.toByte(), 0x40, 0x7F)))
    }

    @Test
    fun bleFrameWithoutTerminatorIsRecognizedByLength() {
        // Resposta real do pedal via BLE-MIDI em 2026-12-17 (consulta de
        // firmware): 21 bytes, sem o F7 final. O quadro completo teria 22.
        val ble = byteArrayOf(
            0xF0.toByte(), 0x0F, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x06,
            0x01, 0x02, 0x01, 0x0A, 0x00, 0x06, 0x00, 0x00, 0x00, 0x01,
            0x00, 0x01,
        )
        assertEquals(21, SysexFraming.wireLengthWithoutTerminator(ble))
        val parsed = SysexFraming.parsePacket(ble + 0xF7.toByte())
        assertTrue(parsed != null && parsed.crcOk)
        assertArrayEquals(
            byteArrayOf(0x12, 0x1A, 0x06, 0x00, 0x01, 0x01),
            parsed!!.payload,
        )
        // Prefixo curto demais ainda não decide.
        assertEquals(null, SysexFraming.wireLengthWithoutTerminator(ble.copyOf(5)))
    }

    @Test
    fun bleLargeFrameIsRecognizedByLength() {
        // Por BLE o pedal responde em quadros de 100 bytes de payload
        // (2026-12-18: ler preset = 5 quadros). O fechamento por tamanho
        // não pode limitar o len aos 19 bytes do USB.
        val payload = ByteArray(100) { it.toByte() }
        val body = byteArrayOf(0, 5, 3, 100) + payload
        body[0] = Crc8.compute(byteArrayOf(0, 5, 3, 100) + payload).toByte()
        val wire = ByteArray(1 + body.size * 2)
        wire[0] = 0xF0.toByte()
        for (i in body.indices) {
            wire[1 + i * 2] = (body[i].toInt() shr 4 and 0x0F).toByte()
            wire[2 + i * 2] = (body[i].toInt() and 0x0F).toByte()
        }
        assertEquals(wire.size, SysexFraming.wireLengthWithoutTerminator(wire))
        val parsed = SysexFraming.parsePacket(wire + 0xF7.toByte())
        assertTrue(parsed != null && parsed.crcOk && parsed.total == 5 && parsed.index == 3)
        assertArrayEquals(payload, parsed!!.payload)
    }

    @Test
    fun presetWireRoundTrip() {
        val original = Preset.blank("Teste").copy(
            volume = 77,
            tempo = 132,
            mask = 0b1010101010,
            models = listOf(0x1b, 0, 0x03000000, 0x07000001, 0x0A000001, 0x01000035, 0x04000000, 0x0B000000, 0x0C00000B, 0x0F000000),
            params = List(10) { b -> List(8) { k -> (b * 8 + k).toFloat() } },
        )
        val wire = Preset.encodeWire(original, 5)
        assertEquals(Preset.WIRE_SIZE, wire.size)
        val back = Preset.decodeWire(wire)
        assertEquals(original.name, back.name)
        assertEquals(original.volume, back.volume)
        assertEquals(original.tempo, back.tempo)
        assertEquals(original.mask, back.mask)
        assertEquals(original.order, back.order)
        assertEquals(original.models, back.models)
        assertEquals(original.params, back.params)
    }

    @Test
    fun presetWireRejectsUnknownLayout() {
        val wire = Preset.encodeWire(Preset.blank(), 0)
        wire[0x16] = 0x12
        assertThrows(IllegalArgumentException::class.java) { Preset.decodeWire(wire) }
    }

    @Test
    fun presetProblems() {
        val bad = Preset.blank().copy(volume = 101)
        assertTrue(bad.problems().isNotEmpty())
        assertTrue(Preset.blank().problems().isEmpty())
        val badOrder = Preset.blank().copy(order = listOf(0, 0, 2, 3, 4, 5, 6, 7, 8, 9))
        assertTrue(badOrder.problems().isNotEmpty())
    }

    @Test
    fun prstRoundTrip() {
        val original = Preset.blank("MeuPreset").copy(volume = 63, tempo = 120)
        val bytes = Preset.encodePrst(original)
        assertEquals(Preset.PRST_SIZE, bytes.size)
        assertEquals("GP-5", String(bytes.copyOfRange(0, 4)))
        val back = Preset.decodePrst(bytes)
        assertEquals("MeuPreset", back.name)
        assertEquals(63, back.volume)
        assertEquals(120, back.tempo)
        assertEquals(original.mask, back.mask)
        assertEquals(original.order, back.order)
        assertEquals(original.models, back.models)
        assertEquals(original.params, back.params)
    }

    @Test
    fun prstRejectsBadCrc() {
        val bytes = Preset.encodePrst(Preset.blank())
        bytes[100] = (bytes[100].toInt() xor 0xFF).toByte()
        assertThrows(IllegalArgumentException::class.java) { Preset.decodePrst(bytes) }
    }

    @Test
    fun prstRejectsWrongSize() {
        assertThrows(IllegalArgumentException::class.java) {
            Preset.decodePrst(ByteArray(100))
        }
    }

    @Test
    fun forbiddenCommandsAreBlockedBeforeSending() {
        for (fn in Gp5Protocol.FORBIDDEN_SET_COMMANDS) {
            assertThrows(ForbiddenCommandException::class.java) {
                Gp5Protocol.checkAllowedSetCommand(fn)
            }
        }
        // Comandos permitidos passam.
        Gp5Protocol.checkAllowedSetCommand(0x4F)
        Gp5Protocol.checkAllowedSetCommand(0x48)
        Gp5Protocol.checkAllowedSetCommand(0x43)
    }

    @Test
    fun ccMessages() {
        assertArrayEquals(byteArrayOf(0xB0.toByte(), 0, 5), CcMap.selectPreset(5))
        val bankUp = CcMap.ccMessage(CcMap.BANK_UP, 127)
        assertEquals(0xB0.toByte(), bankUp[0])
        assertEquals(CcMap.BANK_UP.toByte(), bankUp[1])
        assertEquals(127.toByte(), bankUp[2])
    }

    @Test
    fun catalogLoads() {
        val json = javaClass.classLoader!!.getResource("catalog-gp5.json")!!.readText()
        val effects = Catalog.load(json)
        assertEquals(209, effects.size)
        assertEquals(825, effects.sumOf { it.params.size })
        val amps = Catalog.byModule(effects, 3)
        assertEquals(32, amps.size)
        val foxy = amps.first { it.title == "Voxy 30HW Norm" }
        assertEquals("VOX AC30", foxy.origin)
        assertTrue(foxy.params.any { it.name == "Gain" })
        assertEquals("Foxy 30N", Catalog.byFxid(effects, 0x07000011)?.name)
    }

    // ---- fim a fim contra o pedal simulado ----

    @Test
    fun fakePedalListAndRead() {
        val link = FakePedalLink()
        val list = Gp5Protocol.listPresets(link)
        assertEquals(100, list.size)
        assertEquals("Fabrica 00", list[0].name)
        val preset = Gp5Protocol.readPreset(link, 0)
        assertEquals("Fabrica 00", preset.name)
        assertEquals(50, preset.volume)
    }

    @Test
    fun fakePedalFirmwareIsV106() {
        val link = FakePedalLink()
        assertTrue(Gp5Protocol.isStockFirmware(link))
        assertEquals(Gp5Protocol.FIRMWARE_V106, Gp5Protocol.firmwareConstant(link))
    }

    @Test
    fun fakePedalLiveParamAndWriteBack() {
        val link = FakePedalLink()
        assertTrue(Gp5Protocol.Live.param(link, 3, 0, 42f))
        val edited = Gp5Protocol.readEditBuffer(link)
        assertEquals(42f, edited.params[3][0], 0.001f)
        assertTrue(Gp5Protocol.hasUnsavedEdits(link))
        // Salvar no pedal e ler de volta.
        val saved = Gp5Protocol.writePreset(link, 7, edited.copy(name = "Teste7"))
        assertEquals("Teste7", saved.name)
        assertEquals(42f, Gp5Protocol.readPreset(link, 7).params[3][0], 0.001f)
        assertFalse(Gp5Protocol.hasUnsavedEdits(link))
    }

    @Test
    fun fakePedalSelectAndBlockToggle() {
        val link = FakePedalLink()
        assertTrue(Gp5Protocol.Live.select(link, 42))
        assertEquals(42, Gp5Protocol.currentPreset(link))
        assertTrue(Gp5Protocol.Live.blockOn(link, 3, false))
        assertFalse(Gp5Protocol.readEditBuffer(link).isBlockOn(3))
        assertTrue(Gp5Protocol.Live.blockOn(link, 3, true))
        assertTrue(Gp5Protocol.readEditBuffer(link).isBlockOn(3))
    }

    @Test
    fun fakePedalRefusesForbiddenCommand() {
        val link = FakePedalLink()
        assertThrows(ForbiddenCommandException::class.java) {
            Gp5Protocol.command(link, byteArrayOf(0x11, 0x6F))
        }
        assertThrows(ForbiddenCommandException::class.java) {
            Gp5Protocol.command(link, byteArrayOf(0x11, 0x5A, 0, 0))
        }
    }

    @Test
    fun fakePedalRename() {
        val link = FakePedalLink()
        val renamed = Gp5Protocol.renamePreset(link, 3, "Novo")
        assertEquals("Novo", renamed.name)
        assertEquals("Novo", Gp5Protocol.readPreset(link, 3).name)
    }
}
