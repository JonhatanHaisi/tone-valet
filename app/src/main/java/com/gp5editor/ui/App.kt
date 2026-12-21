package com.gp5editor.ui

import android.app.Application
import android.bluetooth.BluetoothDevice
import android.media.midi.MidiDeviceInfo
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gp5editor.data.CatalogRepository
import com.gp5editor.data.PresetRepository
import com.gp5editor.protocol.Catalog
import com.gp5editor.protocol.CcMap
import com.gp5editor.protocol.Effect
import com.gp5editor.protocol.Gp5Protocol
import com.gp5editor.protocol.MidiLink
import com.gp5editor.protocol.NoAnswerException
import com.gp5editor.protocol.Preset
import com.gp5editor.transport.AndroidMidiTransport
import com.gp5editor.transport.BleMidiScanner
import com.gp5editor.transport.FakePedalLink
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Estado da conexão com o pedal.
 */
sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data object Connecting : ConnectionState
    data class Connected(val transport: String, val firmwareOk: Boolean) : ConnectionState
    data class Error(val message: String) : ConnectionState
}

class Gp5ViewModel(app: Application) : AndroidViewModel(app) {
    private val catalogRepo = CatalogRepository(app)
    private val presetRepo = PresetRepository(File(app.filesDir, "backup"))

    private val _connection = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val connection: StateFlow<ConnectionState> = _connection

    private val _catalog = MutableStateFlow<List<Effect>>(emptyList())
    val catalog: StateFlow<List<Effect>> = _catalog

    private val _presetList = MutableStateFlow<List<Gp5Protocol.PresetListEntry>>(emptyList())
    val presetList: StateFlow<List<Gp5Protocol.PresetListEntry>> = _presetList

    private val _currentPreset = MutableStateFlow<Preset?>(null)
    val currentPreset: StateFlow<Preset?> = _currentPreset

    private val _currentIndex = MutableStateFlow(0)
    val currentIndex: StateFlow<Int> = _currentIndex

    private val _selectedBlock = MutableStateFlow(3) // AMP por padrão
    val selectedBlock: StateFlow<Int> = _selectedBlock

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    private val _backupDone = MutableStateFlow(presetRepo.hasBackup())
    val backupDone: StateFlow<Boolean> = _backupDone

    private val _backupProgress = MutableStateFlow(0)
    val backupProgress: StateFlow<Int> = _backupProgress

    private val _bleScanning = MutableStateFlow(false)
    val bleScanning: StateFlow<Boolean> = _bleScanning

    private val _bleDevices = MutableStateFlow<List<BluetoothDevice>>(emptyList())
    val bleDevices: StateFlow<List<BluetoothDevice>> = _bleDevices

    private var bleScanner: BleMidiScanner? = null

    private var link: MidiLink? = null
    private var androidTransport: AndroidMidiTransport? = null

    // O protocolo só permite uma mensagem por vez no mesmo link: duas
    // consultas em paralelo misturam os quadros das respostas e as duas
    // caem em timeout/retry (era o que deixava tudo lento e fazia a lista
    // de presets falhar enquanto a leitura de 1 preset passava).
    private val linkMutex = Mutex()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { catalogRepo.load() }.onSuccess { _catalog.value = it }
        }
    }

    fun dismissMessage() {
        _message.value = null
    }

    fun showMessage(msg: String) {
        _message.value = msg
    }

    /** Diagnóstico de recepção para mensagens de erro (bytes/quadros/último). */
    private fun rxDiag(): String = androidTransport?.let {
        " (bytes: ${it.rxByteCount}, quadros: ${it.framesReceived}" +
            if (it.lastFrameHex.isNotEmpty()) ", último quadro: ${it.lastFrameHex})" else ")"
    } ?: ""

    fun selectBlock(block: Int) {
        _selectedBlock.value = block
    }

    /** Modo demonstração: pedal simulado, sem hardware. */
    fun connectDemo() {
        viewModelScope.launch(Dispatchers.IO) {
            _connection.value = ConnectionState.Connecting
            val fake = FakePedalLink()
            link = fake
            afterConnect(fake, "Demonstração (pedal simulado)")
        }
    }

    fun connectUsb(info: MidiDeviceInfo) {
        runCatching { androidTransport?.close() }
        androidTransport = null
        link = null
        _connection.value = ConnectionState.Connecting
        AndroidMidiTransport.openUsb(
            getApplication(),
            info,
            onOpened = { transport ->
                androidTransport = transport
                viewModelScope.launch(Dispatchers.IO) { afterConnect(transport, "USB-MIDI") }
            },
            onError = { e -> _connection.value = ConnectionState.Error(e.message ?: "falha ao conectar") },
        )
    }

    /** Scan BLE pelo serviço BLE-MIDI do GP-5 (não precisa parear nas configurações). */
    fun startBleScan() {
        val scanner = BleMidiScanner(getApplication()).also { bleScanner = it }
        _bleDevices.value = emptyList()
        _bleScanning.value = true
        scanner.scan(
            onFound = { device ->
                if (_bleDevices.value.none { it.address == device.address }) {
                    _bleDevices.value = _bleDevices.value + device
                }
            },
            onError = { e ->
                _bleScanning.value = false
                _message.value = "Scan Bluetooth falhou: ${e.message}"
            },
        )
    }

    fun stopBleScan() {
        bleScanner?.stopScan()
        _bleScanning.value = false
    }

    fun connectBluetooth(device: BluetoothDevice, attempt: Int = 0) {
        stopBleScan()
        // Fecha uma conexão anterior antes de abrir outra: deixar a antiga
        // aberta faz o pedal (que aceita uma conexão BLE por vez) recusar a
        // nova, e aí nada responde (0 bytes / broken pipe) até fechar o app.
        runCatching { androidTransport?.close() }
        androidTransport = null
        link = null
        _connection.value = ConnectionState.Connecting
        AndroidMidiTransport.openBluetooth(
            getApplication(),
            device,
            onOpened = { transport ->
                androidTransport = transport
                // Se a primeira tentativa não responder nada, reabre a
                // conexão uma vez sozinho — é o que o usuário fazia na mão
                // fechando e abrindo o app (confirmado em 2026-12-18).
                val retry = if (attempt == 0) {
                    {
                        viewModelScope.launch(Dispatchers.IO) {
                            delay(1000)
                            connectBluetooth(device, attempt = 1)
                        }
                        Unit
                    }
                } else {
                    null
                }
                viewModelScope.launch(Dispatchers.IO) {
                    afterConnect(transport, "BLE-MIDI", retry)
                }
            },
            onError = { e -> _connection.value = ConnectionState.Error(e.message ?: "falha ao conectar por Bluetooth") },
        )
    }

    private fun afterConnect(
        link: MidiLink,
        transportName: String,
        retryConnect: (() -> Unit)? = null,
    ) {
        this.link = link
        viewModelScope.launch(Dispatchers.IO) {
            // BLE: a conexão ainda está assentando quando o Android devolve
            // o dispositivo; mandar SysEx na hora faz o pedal não responder
            // (e depois a conexão cai, "broken pipe").
            if (transportName == "BLE-MIDI") delay(2000)
            val firmwareCheck = runCatching { linkMutex.withLock { Gp5Protocol.isStockFirmware(link) } }
            if (firmwareCheck.isFailure && retryConnect != null) {
                // Conexão morta logo de cara (0 bytes / broken pipe): reabre
                // uma vez em vez de mostrar erro e seguir com link quebrado.
                retryConnect()
                return@launch
            }
            val firmwareOk = firmwareCheck.getOrDefault(false)
            when {
                firmwareCheck.isFailure -> {
                    val diag = (androidTransport)?.let {
                        " (bytes recebidos do pedal: ${it.rxByteCount}" +
                            if (it.lastRxHex.isNotEmpty()) ", último: ${it.lastRxHex})" else ")"
                    } ?: ""
                    _message.value = "Não consegui confirmar o firmware do pedal nessa conexão. " +
                        "Se for Bluetooth, aproxima o celular do pedal, desconecta e conecta de novo.$diag"
                }
                !firmwareOk ->
                    _message.value = "Atenção: o firmware do pedal não é o V1.0.6 esperado. " +
                        "O app só foi validado com o firmware original V1.0.6."
            }
            _connection.value = ConnectionState.Connected(transportName, firmwareOk)
            // Sequencial, não em paralelo: lista primeiro, depois o preset.
            runCatching { linkMutex.withLock { Gp5Protocol.listPresets(link) } }
                .onSuccess { _presetList.value = it }
                .onFailure { _message.value = "Não consegui listar os presets: ${it.message}${rxDiag()}" }
            loadPresetBlocking(link, _currentIndex.value)
        }
    }

    private suspend fun loadPresetBlocking(l: MidiLink, n: Int) {
        _currentIndex.value = n
        _busy.value = true
        runCatching { linkMutex.withLock { Gp5Protocol.readPreset(l, n) } }
            .onSuccess { _currentPreset.value = it }
            .onFailure { _message.value = "Não consegui ler o preset ${Preset.label(n)}: ${it.message}${rxDiag()}" }
        _busy.value = false
    }

    fun disconnect() {
        runCatching { androidTransport?.close() }
        androidTransport = null
        link = null
        _connection.value = ConnectionState.Disconnected
        _currentPreset.value = null
        _presetList.value = emptyList()
    }

    fun refreshPresetList() {
        val l = link ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { linkMutex.withLock { Gp5Protocol.listPresets(l) } }
                .onSuccess { _presetList.value = it }
                .onFailure { _message.value = "Não consegui listar os presets: ${it.message}${rxDiag()}" }
        }
    }

    fun loadPreset(n: Int) {
        val l = link ?: return
        viewModelScope.launch(Dispatchers.IO) { loadPresetBlocking(l, n) }
    }

    /** Troca de preset direta por CC#0 (confirmado ao vivo em 2026-12-11). */
    fun selectPresetCc(n: Int) {
        val l = link ?: return
        viewModelScope.launch(Dispatchers.IO) {
            linkMutex.withLock { runCatching { l.send(CcMap.selectPreset(n)) } }
            loadPresetBlocking(l, n)
        }
    }

    fun backupAll() {
        val l = link ?: return
        viewModelScope.launch(Dispatchers.IO) {
            _busy.value = true
            runCatching {
                linkMutex.withLock { presetRepo.backupAll(l) { done, _, _ -> _backupProgress.value = done } }
            }.onSuccess {
                _backupDone.value = true
                _message.value = "Backup pronto: 100 presets salvos em .prst."
            }.onFailure {
                _message.value = "O backup falhou: ${it.message}"
            }
            _busy.value = false
        }
    }

    /** Edição ao vivo (RAM): muda o parâmetro no pedal na hora, sem salvar no flash. */
    fun setParamLive(block: Int, slot: Int, value: Float) {
        val l = link ?: return
        val preset = _currentPreset.value ?: return
        _currentPreset.value = preset.withParam(block, slot, value)
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { linkMutex.withLock { Gp5Protocol.Live.param(l, block, slot, value) } }
                .onFailure { _message.value = "Não consegui mudar o parâmetro: ${it.message}" }
        }
    }

    fun setBlockOn(block: Int, on: Boolean) {
        val l = link ?: return
        val preset = _currentPreset.value ?: return
        _currentPreset.value = preset.withBlockOn(block, on)
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { linkMutex.withLock { Gp5Protocol.Live.blockOn(l, block, on) } }
                .onFailure { _message.value = "Não consegui ligar/desligar o bloco: ${it.message}" }
        }
    }

    fun setModel(block: Int, effect: Effect) {
        val l = link ?: return
        val preset = _currentPreset.value ?: return
        val defaults = effect.params.map { it.default }
        val newParams = preset.params[block].mapIndexed { i, old ->
            if (i < defaults.size) defaults[i] else old
        }
        val updated = preset.withModel(block, effect.fxid)
            .copy(params = preset.params.mapIndexed { b, row -> if (b == block) newParams else row })
        _currentPreset.value = updated
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { linkMutex.withLock { Gp5Protocol.Live.model(l, block, effect.fxid) } }
                .onFailure { _message.value = "Não consegui trocar o modelo: ${it.message}" }
        }
    }

    /** Salvar no pedal (flash): só libera depois do backup. */
    fun saveToPedal() {
        val l = link ?: return
        val preset = _currentPreset.value ?: return
        if (!_backupDone.value) {
            _message.value = "Faça o backup dos 100 presets antes de salvar no pedal."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _busy.value = true
            runCatching { linkMutex.withLock { Gp5Protocol.writePreset(l, _currentIndex.value, preset) } }
                .onSuccess {
                    _currentPreset.value = it
                    _message.value = "Preset ${Preset.label(_currentIndex.value)} salvo no pedal."
                    refreshPresetList()
                }
                .onFailure { _message.value = "Não consegui salvar: ${it.message}" }
            _busy.value = false
        }
    }

    fun effectFor(block: Int): Effect? {
        val preset = _currentPreset.value ?: return null
        return Catalog.byFxid(_catalog.value, preset.models[block])
    }
}

@Composable
fun Gp5App(viewModel: Gp5ViewModel) {
    val connection by viewModel.connection.collectAsState()
    val message by viewModel.message.collectAsState()
    var showAmpPicker by remember { mutableStateOf(false) }
    var showBackupDialog by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text("Tone Valet", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("Editor de pedaleira", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(12.dp))
        when (val c = connection) {
            is ConnectionState.Disconnected -> DeviceScreen(
                viewModel = viewModel,
                onDemo = { viewModel.connectDemo() },
            )
            is ConnectionState.Connecting -> {
                CircularProgressIndicator()
                Text("Conectando…", modifier = Modifier.padding(top = 8.dp))
            }
            is ConnectionState.Error -> {
                Text("Falha na conexão: ${c.message}", color = Color(0xFFB00020))
                Spacer(Modifier.height(8.dp))
                Button(onClick = { viewModel.connectDemo() }) { Text("Tentar modo demonstração") }
            }
            is ConnectionState.Connected -> {
                ConnectionBar(
                    transport = c.transport,
                    firmwareOk = c.firmwareOk,
                    onDisconnect = { viewModel.disconnect() },
                    onBackup = { showBackupDialog = true },
                )
                Spacer(Modifier.height(8.dp))
                PresetList(viewModel)
                Spacer(Modifier.height(8.dp))
                ChainEditor(
                    viewModel = viewModel,
                    onPickAmp = { showAmpPicker = true },
                    onSave = { viewModel.saveToPedal() },
                )
            }
        }
        if (showAmpPicker) {
            AmpPickerDialog(viewModel, onClose = { showAmpPicker = false })
        }
        if (showBackupDialog) {
            BackupDialog(viewModel, onClose = { showBackupDialog = false })
        }
    }
    message?.let { msg ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissMessage() },
            confirmButton = { TextButton(onClick = { viewModel.dismissMessage() }) { Text("Ok") } },
            text = { Text(msg) },
        )
    }
}


/**
 * Ilustração da pedaleira desenhada em Canvas, seguindo a imagem de
 * referência aprovada em 2026-12-21: corpo escuro, knobs, display com
 * forma de onda âmbar, footswitches com anel âmbar e anéis de scan.
 */
@Composable
private fun PedalIllustration() {
    val amber = Color(0xFFFFB340)
    Canvas(modifier = Modifier.fillMaxWidth().height(240.dp)) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        // Anéis de scan ao redor do pedal.
        for (i in 1..3) {
            drawCircle(
                color = amber.copy(alpha = 0.22f - i * 0.05f),
                radius = size.minDimension * (0.30f + i * 0.09f),
                center = Offset(cx, cy + size.height * 0.06f),
                style = Stroke(width = 2f),
            )
        }
        // Corpo do pedal.
        val bodyW = size.width * 0.62f
        val bodyH = size.height * 0.62f
        val left = cx - bodyW / 2f
        val top = cy - bodyH / 2f
        drawRoundRect(
            color = Color(0xFF232327),
            topLeft = Offset(left, top),
            size = Size(bodyW, bodyH),
            cornerRadius = CornerRadius(28f, 28f),
        )
        drawRoundRect(
            color = amber.copy(alpha = 0.45f),
            topLeft = Offset(left, top),
            size = Size(bodyW, bodyH),
            cornerRadius = CornerRadius(28f, 28f),
            style = Stroke(width = 2.5f),
        )
        // Knobs.
        for (i in 0..4) {
            val kx = left + bodyW * (0.16f + i * 0.17f)
            val ky = top + bodyH * 0.16f
            drawCircle(Color(0xFF101012), bodyW * 0.045f, Offset(kx, ky))
            drawCircle(
                amber.copy(alpha = 0.8f), bodyW * 0.045f, Offset(kx, ky),
                style = Stroke(width = 2f),
            )
            drawLine(
                amber, Offset(kx, ky),
                Offset(kx, ky - bodyW * 0.04f), strokeWidth = 3f,
            )
        }
        // Display com forma de onda.
        val dispW = bodyW * 0.44f
        val dispH = bodyH * 0.26f
        val dispLeft = cx - dispW / 2f
        val dispTop = top + bodyH * 0.30f
        drawRoundRect(
            color = Color(0xFF2A1D0D),
            topLeft = Offset(dispLeft, dispTop),
            size = Size(dispW, dispH),
            cornerRadius = CornerRadius(14f, 14f),
        )
        drawRoundRect(
            color = amber.copy(alpha = 0.6f),
            topLeft = Offset(dispLeft, dispTop),
            size = Size(dispW, dispH),
            cornerRadius = CornerRadius(14f, 14f),
            style = Stroke(width = 2f),
        )
        val wave = Path().apply {
            val midY = dispTop + dispH / 2f
            moveTo(dispLeft + dispW * 0.08f, midY)
            cubicTo(
                dispLeft + dispW * 0.30f, midY - dispH * 0.42f,
                dispLeft + dispW * 0.42f, midY + dispH * 0.36f,
                dispLeft + dispW * 0.58f, midY - dispH * 0.10f,
            )
            cubicTo(
                dispLeft + dispW * 0.72f, midY - dispH * 0.40f,
                dispLeft + dispW * 0.84f, midY + dispH * 0.18f,
                dispLeft + dispW * 0.93f, midY,
            )
        }
        drawPath(wave, amber, style = Stroke(width = 4f))
        // Footswitches com anel âmbar.
        for (fx in listOf(left + bodyW * 0.22f, left + bodyW * 0.78f)) {
            val fy = top + bodyH * 0.80f
            drawCircle(amber.copy(alpha = 0.18f), bodyW * 0.085f, Offset(fx, fy))
            drawCircle(
                amber, bodyW * 0.075f, Offset(fx, fy),
                style = Stroke(width = 3f),
            )
            drawCircle(Color(0xFF3A3A40), bodyW * 0.045f, Offset(fx, fy))
            drawCircle(Color(0xFF8A8A92), bodyW * 0.028f, Offset(fx, fy))
        }
    }
}

@Composable
private fun DeviceScreen(viewModel: Gp5ViewModel, onDemo: () -> Unit) {
    // Tela inicial (implementação real, 2026-12-21): só scan + seleção.
    // USB tem prioridade: se houver pedal no cabo, o scan Bluetooth nem
    // roda; se o cabo for plugado com a tela aberta, a preferência volta
    // pro USB na hora (polling de 1s enquanto a tela está aberta).
    val context = androidx.compose.ui.platform.LocalContext.current
    var usbDevices by remember { mutableStateOf<List<MidiDeviceInfo>>(emptyList()) }
    val bleScanning by viewModel.bleScanning.collectAsState()
    val bleDevices by viewModel.bleDevices.collectAsState()
    val blePermissions = rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        if (granted.values.all { it }) viewModel.startBleScan()
        else viewModel.showMessage("Sem a permissão de Bluetooth só dá pra conectar pelo cabo USB.")
    }

    fun blePermsMissing(): Array<String> {
        val perms = if (android.os.Build.VERSION.SDK_INT >= 31) {
            arrayOf(
                android.Manifest.permission.BLUETOOTH_SCAN,
                android.Manifest.permission.BLUETOOTH_CONNECT,
            )
        } else {
            arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION)
        }
        return perms.filter {
            androidx.core.content.ContextCompat.checkSelfPermission(context, it) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
        }.toTypedArray()
    }

    // Scan automático ao abrir: USB primeiro; sem USB, Bluetooth.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        usbDevices = runCatching { AndroidMidiTransport.listMidiDevices(context) }
            .getOrDefault(emptyList())
        if (usbDevices.isEmpty()) {
            val missing = blePermsMissing()
            if (missing.isEmpty()) viewModel.startBleScan() else blePermissions.launch(missing)
        }
    }
    // USB plugado/desplugado com a tela aberta muda a preferência.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            val now = runCatching { AndroidMidiTransport.listMidiDevices(context) }
                .getOrDefault(emptyList())
            val hadUsb = usbDevices.isNotEmpty()
            usbDevices = now
            when {
                now.isNotEmpty() && viewModel.bleScanning.value -> viewModel.stopBleScan()
                now.isEmpty() && hadUsb && blePermsMissing().isEmpty() &&
                    !viewModel.bleScanning.value -> viewModel.startBleScan()
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(8.dp))
        PedalIllustration()
        Spacer(Modifier.height(16.dp))
        if (usbDevices.isEmpty() && bleDevices.isEmpty()) {
            CircularProgressIndicator()
            Spacer(Modifier.height(16.dp))
            Text("Procurando sua pedaleira…", style = MaterialTheme.typography.titleMedium)
            Text(
                "USB tem prioridade. Se não houver cabo, procuro por Bluetooth.",
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Sem cabo? Ligue o Bluetooth no pedal segurando o knob PARA.",
                style = MaterialTheme.typography.bodySmall,
            )
        } else {
            Text("Pedaleira encontrada", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(12.dp))
        }
        // USB primeiro (prioridade); Bluetooth só aparece sem cabo.
        usbDevices.forEach { info ->
            val name = info.properties.getString(MidiDeviceInfo.PROPERTY_NAME) ?: "Pedaleira"
            Card(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    .clickable { viewModel.connectUsb(info) },
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                ),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text(name, fontWeight = FontWeight.Bold)
                    Text("USB · toque para conectar", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (usbDevices.isEmpty()) {
            bleDevices.forEach { device ->
                Card(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        .clickable { viewModel.connectBluetooth(device) },
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(device.name ?: "Pedaleira", fontWeight = FontWeight.Bold)
                        Text("Bluetooth · toque para conectar", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (bleDevices.isNotEmpty() && bleScanning) {
                Text("Ainda procurando…", style = MaterialTheme.typography.bodySmall)
            }
        }
        Spacer(Modifier.height(24.dp))
        TextButton(onClick = onDemo) { Text("Modo demonstração (sem pedal)") }
    }
}

@Composable
private fun ConnectionBar(transport: String, firmwareOk: Boolean, onDisconnect: () -> Unit, onBackup: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Conectado: $transport", fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(8.dp))
        Text(if (firmwareOk) "Firmware V1.0.6 ✓" else "Firmware diferente ⚠")
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onBackup) { Text("Backup") }
        TextButton(onClick = onDisconnect) { Text("Sair") }
    }
}

@Composable
private fun PresetList(viewModel: Gp5ViewModel) {
    val list by viewModel.presetList.collectAsState()
    val current by viewModel.currentIndex.collectAsState()
    Text("Presets", style = MaterialTheme.typography.titleMedium)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(list.ifEmpty { (0 until 100).map { Gp5Protocol.PresetListEntry(it, it, "") } }) { _, entry ->
            val selected = entry.n == current
            Card(
                modifier = Modifier.clickable { viewModel.selectPresetCc(entry.n) },
                colors = CardDefaults.cardColors(
                    containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                Column(Modifier.padding(10.dp)) {
                    Text(Preset.label(entry.n), fontWeight = FontWeight.Bold)
                    Text(entry.name.ifBlank { "—" }, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun ChainEditor(viewModel: Gp5ViewModel, onPickAmp: () -> Unit, onSave: () -> Unit) {
    val preset by viewModel.currentPreset.collectAsState()
    val catalog by viewModel.catalog.collectAsState()
    val selectedBlock by viewModel.selectedBlock.collectAsState()
    val backupDone by viewModel.backupDone.collectAsState()
    val busy by viewModel.busy.collectAsState()
    val currentIndex by viewModel.currentIndex.collectAsState()
    val p = preset
    if (p == null) {
        Text("Lendo preset…")
        return
    }
    Text("${Preset.label(currentIndex)} ${p.name}", style = MaterialTheme.typography.titleLarge)
    Text("Volume ${p.volume} · BPM ${p.tempo}", style = MaterialTheme.typography.bodySmall)
    Spacer(Modifier.height(8.dp))
    // Cadeia de 10 blocos (mesmo layout da tela principal do app oficial, em pt-BR).
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        itemsIndexed(p.order) { _, block ->
            val effect = Catalog.byFxid(catalog, p.models[block])
            val on = p.isBlockOn(block)
            val selected = block == selectedBlock
            Card(
                modifier = Modifier.clickable { viewModel.selectBlock(block) },
                colors = CardDefaults.cardColors(
                    containerColor = when {
                        selected -> MaterialTheme.colorScheme.primary
                        !on -> Color(0xFF666666)
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    },
                ),
            ) {
                Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(Catalog.MODULES.first { it.first == block }.second, fontWeight = FontWeight.Bold)
                    Text(effect?.title ?: "—", style = MaterialTheme.typography.bodySmall)
                    Text(if (on) "ligado" else "desligado", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    val effect = Catalog.byFxid(catalog, p.models[selectedBlock])
    if (effect != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(effect.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Switch(
                checked = p.isBlockOn(selectedBlock),
                onCheckedChange = { viewModel.setBlockOn(selectedBlock, it) },
            )
        }
        Text("Baseado em: ${effect.origin}", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(4.dp))
        // Troca de modelo: no AMP a lista mostra a imagem do amp original
        // (melhoria pedida pelo usuário); nos outros módulos, lista simples.
        OutlinedButton(onClick = onPickAmp) {
            Text(if (selectedBlock == 3) "Trocar amp (ver imagens)" else "Trocar modelo")
        }
        Spacer(Modifier.height(8.dp))
        effect.params.forEachIndexed { slot, param ->
            val value = p.params[selectedBlock][slot]
            if (param.isToggle) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(param.name, modifier = Modifier.weight(1f))
                    Switch(
                        checked = value >= 0.5f,
                        onCheckedChange = { viewModel.setParamLive(selectedBlock, slot, if (it) 1f else 0f) },
                    )
                }
            } else {
                Text("${param.name}: ${value.toInt()}")
                Slider(
                    value = value,
                    onValueChange = { viewModel.setParamLive(selectedBlock, slot, it) },
                    valueRange = param.min..param.max,
                    steps = ((param.max - param.min) / param.step).toInt().coerceAtLeast(0),
                )
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Button(onClick = onSave, enabled = !busy) {
        Text(if (backupDone) "Salvar no pedal" else "Salvar no pedal (faça o backup primeiro)")
    }
    if (!backupDone) {
        Text("O botão de salvar só libera depois do backup dos 100 presets.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun AmpPickerDialog(viewModel: Gp5ViewModel, onClose: () -> Unit) {
    val catalog by viewModel.catalog.collectAsState()
    val selectedBlock by viewModel.selectedBlock.collectAsState()
    val moduleName = Catalog.MODULE_NAMES_PT[Catalog.MODULES.first { it.first == selectedBlock }.second]
        ?: "modelo"
    val models = Catalog.byModule(catalog, selectedBlock)
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Fechar") } },
        title = { Text(if (selectedBlock == 3) "Escolher amplificador" else "Escolher $moduleName") },
        text = {
            LazyColumn(modifier = Modifier.height(480.dp)) {
                items(models) { model ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable {
                            viewModel.setModel(selectedBlock, model)
                            onClose()
                        }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (selectedBlock == 3) AmpArt(model)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(model.title, fontWeight = FontWeight.Bold)
                            Text("Baseado em ${model.origin}", style = MaterialTheme.typography.bodySmall)
                            Text("${model.params.size} parâmetros", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun BackupDialog(viewModel: Gp5ViewModel, onClose: () -> Unit) {
    val progress by viewModel.backupProgress.collectAsState()
    val backupDone by viewModel.backupDone.collectAsState()
    val busy by viewModel.busy.collectAsState()
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Fechar") } },
        title = { Text("Backup dos presets") },
        text = {
            Column {
                Text("Antes da primeira escrita, o app lê os 100 presets do pedal e salva cada um como arquivo .prst. Se algo der errado depois, dá pra restaurar.")
                Spacer(Modifier.height(12.dp))
                if (backupDone) {
                    Text("Backup pronto ✓ (100 presets salvos)")
                } else if (busy) {
                    Text("Fazendo backup… $progress / 100")
                    CircularProgressIndicator(modifier = Modifier.padding(top = 8.dp))
                } else {
                    Button(onClick = { viewModel.backupAll() }) { Text("Fazer backup agora") }
                }
            }
        },
    )
}
