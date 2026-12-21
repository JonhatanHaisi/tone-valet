package com.gp5editor.transport

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiManager
import android.media.midi.MidiReceiver
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import com.gp5editor.protocol.MidiLink
import com.gp5editor.protocol.SysexFraming
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Transporte MIDI via Android MidiManager — USB-MIDI e BLE-MIDI.
 *
 * O GP-5 aparece para o Android como dispositivo MIDI:
 * - USB: `MidiManager.getDevices()` lista o "GP-5 MIDI" (confirmado no PC
 *   em 2026-12-11; no celular, via OTG, o Android expõe o mesmo endpoint).
 * - BLE: o app oficial usa `MidiManager.openBluetoothDevice()` (BLE-MIDI do
 *   Android, serviço 03b80e5a-ede8-4b33-a751-6ce34ec4c700, characteristic
 *   7772e5db-3868-4112-a1a9-f2669d106bf3 — confirmada ao vivo via nRF Connect
 *   em 2026-12-11). O Android resolve a characteristic internamente; o app
 *   só abre o dispositivo BLE-MIDI e usa as portas MIDI normais.
 *
 * Nos dois casos o framing SysEx é o mesmo (§6.2 da SPEC); só o
 * encapsulamento muda, e o SO cuida dele.
 */
class AndroidMidiTransport private constructor(
    private val device: MidiDevice,
    private val isBle: Boolean = false,
) : MidiLink {
    override val slow: Boolean get() = isBle
    private val inputPort = device.openInputPort(0)
        ?: throw IllegalStateException("não foi possível abrir a porta de entrada MIDI")
    private val queue = ArrayBlockingQueue<ByteArray>(256)
    private val outputPort = device.openOutputPort(0)
        ?: throw IllegalStateException("não foi possível abrir a porta de saída MIDI").also { inputPort.close() }

    // Android MidiReceiver NÃO garante fronteiras de mensagem: um onSend pode
    // trazer meio SysEx, ou vários SysEx juntos. O Web MIDI entrega uma
    // mensagem completa por evento; aqui remontamos o fluxo de bytes em
    // mensagens F0...F7 antes de enfileirar — sem isso, respostas de vários
    // quadros (ler preset = 26 quadros) nunca chegavam inteiras e o pedido
    // caía em "pedal não respondeu", enquanto pedidos de 1 quadro
    // (firmware V1.0.6) funcionavam. Bytes fora de um SysEx são ignorados.
    private val rxBuffer = ByteArrayOutputStream()

    /** Diagnóstico BLE: quantos bytes crus chegaram e a última mensagem. */
    @Volatile var rxByteCount: Int = 0
        private set
    @Volatile var lastRxHex: String = ""
        private set
    /** Diagnóstico: quadros SysEx completos enfileirados e o último deles. */
    @Volatile var framesReceived: Int = 0
        private set
    @Volatile var lastFrameHex: String = ""
        private set

    init {
        outputPort.connect(object : MidiReceiver() {
            override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
                rxByteCount += count
                lastRxHex = msg.copyOfRange(offset, offset + count)
                    .joinToString(" ") { "%02X".format(it) }
                synchronized(rxBuffer) {
                    for (i in offset until offset + count) {
                        val b = msg[i]
                        if (b == 0xF0.toByte()) {
                            // Um F0 novo com quadro anterior aberto: fecha o
                            // anterior com F7 sintético em vez de descartar
                            // (no BLE o F7 final não chega — ver abaixo).
                            if (rxBuffer.size() > 1) enqueueFrame()
                            rxBuffer.reset()
                            rxBuffer.write(b.toInt())
                        } else if (rxBuffer.size() > 0) {
                            rxBuffer.write(b.toInt())
                            if (b == 0xF7.toByte()) {
                                enqueueFrame()
                                rxBuffer.reset()
                            } else {
                                // BLE-MIDI (Android): a resposta do pedal chega
                                // SEM o F7 final (confirmado ao vivo em
                                // 2026-12-17: 4 respostas de 21 bytes à consulta
                                // de firmware, quadro completo teria 22).
                                // Reconhece o quadro completo pelo tamanho do
                                // cabeçalho e fecha com F7 sintético. No USB o
                                // F7 real chega logo depois e é ignorado
                                // (buffer vazio), sem efeito colateral.
                                val expected = SysexFraming.wireLengthWithoutTerminator(
                                    rxBuffer.toByteArray(),
                                )
                                if (expected != null && rxBuffer.size() == expected) {
                                    enqueueFrame()
                                    rxBuffer.reset()
                                }
                            }
                        }
                        // byte fora de SysEx (ex.: CC do pedal): ignora
                    }
                }
            }
        })
    }

    /** Enfileira o quadro montado, acrescentando o F7 se ele não veio (BLE). */
    private fun enqueueFrame() {
        var frame = rxBuffer.toByteArray()
        if (frame.isEmpty() || frame[frame.size - 1] != 0xF7.toByte()) {
            frame += 0xF7.toByte()
        }
        framesReceived++
        lastFrameHex = frame.joinToString(" ") { "%02X".format(it) }
        // put (não offer): a lista de presets tem ~106 quadros e offer
        // descartava silenciosamente quando a fila enchia.
        runCatching { queue.put(frame) }
    }

    override fun send(bytes: ByteArray) {
        try {
            inputPort.send(bytes, 0, bytes.size)
        } catch (e: java.io.IOException) {
            // "Broken pipe" no BLE = a conexão caiu. Vira NoAnswer para o
            // retry do protocolo tratar, com mensagem clara na tela.
            throw com.gp5editor.protocol.NoAnswerException(
                "a conexão com o pedal caiu (${e.message}) — desconecta e conecta de novo",
            )
        }
    }

    override fun receive(timeoutMs: Long): ByteArray? =
        queue.poll(timeoutMs, TimeUnit.MILLISECONDS)

    override fun flush() {
        queue.clear()
        synchronized(rxBuffer) { rxBuffer.reset() }
    }

    fun close() {
        runCatching { inputPort.close() }
        runCatching { outputPort.close() }
        runCatching { device.close() }
    }

    companion object {
        /** Nome que identifica o GP-5 numa porta MIDI (USB ou Bluetooth). */
        fun isGp5Port(name: String?): Boolean {
            if (name.isNullOrBlank() || "Bluetooth" in name) return false
            // "GP-5" sem dígito depois (para não confundir com GP-50).
            return Regex("GP-5(?!\\d)").containsMatchIn(name)
        }

        /** Dispositivos MIDI visíveis: o GP-5 por USB e por BLE-MIDI. */
        fun listMidiDevices(context: Context): List<MidiDeviceInfo> {
            val manager = context.getSystemService(Context.MIDI_SERVICE) as MidiManager
            return manager.devices.filter { info ->
                val props = info.properties
                val name = props.getString(MidiDeviceInfo.PROPERTY_NAME).orEmpty()
                Regex("GP-5(?!\\d)").containsMatchIn(name) ||
                    info.type == MidiDeviceInfo.TYPE_USB ||
                    info.type == MidiDeviceInfo.TYPE_BLUETOOTH
            }
        }

        /**
         * Só dispositivos USB de verdade. listMidiDevices também traz o
         * pedal BLE já conhecido pelo Android ("GP-5 BLE"), que aparecia
         * rotulado como USB na tela inicial (print do usuário, 2026-12-21).
         */
        fun listUsbDevices(context: Context): List<MidiDeviceInfo> =
            listMidiDevices(context).filter { it.type == MidiDeviceInfo.TYPE_USB }

        fun openUsb(context: Context, info: MidiDeviceInfo, onOpened: (AndroidMidiTransport) -> Unit, onError: (Throwable) -> Unit) {
            val manager = context.getSystemService(Context.MIDI_SERVICE) as MidiManager
            manager.openDevice(info, { device ->
                if (device == null) onError(IllegalStateException("o pedal não abriu"))
                else onOpened(AndroidMidiTransport(device))
            }, Handler(Looper.getMainLooper()))
        }

        /** Abre um dispositivo BLE-MIDI já pareado/conectado via Bluetooth. */
        fun openBluetooth(
            context: Context,
            bluetoothDevice: BluetoothDevice,
            onOpened: (AndroidMidiTransport) -> Unit,
            onError: (Throwable) -> Unit,
        ) {
            val manager = context.getSystemService(Context.MIDI_SERVICE) as MidiManager
            manager.openBluetoothDevice(bluetoothDevice, { device ->
                if (device == null) onError(IllegalStateException("o pedal BLE não abriu"))
                else onOpened(AndroidMidiTransport(device, isBle = true))
            }, Handler(Looper.getMainLooper()))
        }
    }
}

/** Scan BLE procurando o serviço BLE-MIDI do GP-5. */
class BleMidiScanner(private val context: Context) {
    companion object {
        val BLE_MIDI_SERVICE_UUID: UUID =
            UUID.fromString("03b80e5a-ede8-4b33-a751-6ce34ec4c700")
    }

    private var callback: ScanCallback? = null

    fun stopScan() {
        val adapter = BluetoothAdapter.getDefaultAdapter() ?: return
        val scanner = adapter.bluetoothLeScanner ?: return
        callback?.let { runCatching { scanner.stopScan(it) } }
        callback = null
    }

    fun scan(onFound: (BluetoothDevice) -> Unit, onError: (Throwable) -> Unit) {
        val adapter = BluetoothAdapter.getDefaultAdapter()
            ?: return onError(IllegalStateException("sem adaptador Bluetooth"))
        if (!adapter.isEnabled) return onError(IllegalStateException("o Bluetooth está desligado"))
        val scanner = adapter.bluetoothLeScanner
            ?: return onError(IllegalStateException("o scanner BLE não está disponível"))
        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(BLE_MIDI_SERVICE_UUID))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                onFound(result.device)
            }

            override fun onScanFailed(errorCode: Int) {
                onError(IllegalStateException("scan BLE falhou: $errorCode"))
            }
        }
        callback = cb
        scanner.startScan(listOf(filter), settings, cb)
    }
}
