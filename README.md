# GP-5 Editor — app Android pt-BR para o Valeton GP-5 (v1)

Editor para o pedal Valeton GP-5 com o **firmware original V1.0.6**.
Não instala firmware, não atualiza firmware e nunca envia os comandos
proibidos da SPEC (§6.3: loader, armazenamento SnapTone/IR, mover preset).

## Por que outro app?

O app oficial (Valeton Suite) segue o **idioma do sistema do pedal** — se o
pedal é chinês, o app fica em chinês e a troca de idioma some. Este app é
**pt-BR por escolha do usuário** e nunca segue o idioma do pedal.

A interface também não é um clone do original: a tela principal de edição
mantém a cadeia de 10 blocos (NR, PRE, DST, N→S, AMP, CAB, EQ, MOD, DLY, RVB)
e os sliders, mas a lista de amps mostra uma **ilustração do amp/pedal
original modelado** (ex.: VOX AC30 no Foxy 30N, Marshall JCM800 no UK 800),
não só texto. As ilustrações são desenhos genéricos em código — sem foto de
produto e sem logo de marca.

## O que a v1 faz

1. **Conectar**: USB-MIDI (OTG) e BLE-MIDI (Android `MidiManager`), mais modo
   demonstração com pedal simulado (sem hardware).
2. **Listar os 100 presets** e ler o preset atual do pedal.
3. **Editar a cadeia**: trocar modelo de qualquer bloco, ligar/desligar
   blocos, mudar parâmetros (sliders/toggles) — ao vivo, na RAM do pedal.
4. **Salvar no pedal** (flash, com leitura de volta) — **só depois do backup**.
5. **Backup**: lê os 100 presets e salva cada um como arquivo `.prst`
   (507 bytes) antes da primeira escrita. Sem backup, o botão de salvar não
   libera.
6. **Importar/exportar `.prst`** (507 bytes, CRC-8).
7. **Troca de preset por CC#0** (seleção direta, confirmada ao vivo).

## Protocolo (SPEC §6)

- SysEx `F0…F7`, nibble encoding (high primeiro), quadros
  `[crc, total, index, len, …payload]`, máx. 19 bytes/quadro, CRC-8
  polinômio 0x07, tipos `0x11` set / `0x12` read / `0x14` ACK.
- Uma mensagem por vez, ACK por quadro intermediário, retry até 4x com
  backoff de 600 ms x tentativa.
- Preset no fio: 488 bytes; arquivo `.prst`: 507 bytes; registro em flash:
  475 bytes.
- **Mapa CC ao vivo (2026-12-11, SendMIDI por USB)**: CC#0 seleciona preset
  direto; CC#22/23 bank −10/+10; CC#29/30 são patch de música/setlist (não
  de preset); CC#24/25 e CC#48–57 **não tiveram efeito** — por isso
  trocar de preset e ligar blocos vai por SysEx, não por CC.
- **BLE confirmado ao vivo** (nRF Connect, 2026-12-11): serviço BLE-MIDI
  `03b80e5a-ede8-4b33-a751-6ce34ec4c700`, characteristic
  `7772e5db-3868-4112-a1a9-f2669d106bf3` (NOTIFY, READ, WRITE NO RESPONSE).
  O app usa o BLE-MIDI do Android (`MidiManager.openBluetoothDevice`), o
  mesmo framing SysEx do USB.

## Como compilar

Pré-requisitos: JDK 17, Android SDK (API 34, build-tools 34), Android Studio
ou Gradle 8.11.

### Verificação feita nesta VM (sem Gradle)

O Gradle não roda nesta VM (ver nota sobre o `gradlew` abaixo), então o
núcleo do protocolo foi compilado e testado direto com o `kotlinc`:

```bash
kotlinc -jvm-target 17 -d /tmp/gp5test/classes \
  app/src/main/java/com/gp5editor/protocol/*.kt \
  app/src/main/java/com/gp5editor/transport/FakePedal.kt
kotlinc -jvm-target 17 \
  -cp /tmp/gp5test/classes:junit.jar:hamcrest.jar \
  -d /tmp/gp5test/test-classes \
  app/src/test/java/com/gp5editor/protocol/ProtocolTest.kt
java -cp /tmp/gp5test/classes:/tmp/gp5test/test-classes:kotlin-stdlib.jar:junit.jar:hamcrest.jar \
  org.junit.runner.JUnitCore com.gp5editor.protocol.ProtocolTest
# Resultado: OK (19 tests)
```

Os 19 testes cobrem: CRC-8, framing SysEx (round-trip de 488 bytes em 26
quadros, rejeição de CRC corrompido), preset 488 bytes (round-trip e rejeição
de layout desconhecido), `.prst` 507 bytes (round-trip, CRC inválido,
tamanho errado), bloqueio de comandos proibidos, mapa CC, catálogo
(209 efeitos / 825 parâmetros) e fim a fim contra o pedal simulado (listar,
ler, editar ao vivo, salvar com leitura de volta, renomear, selecionar).

O código Android/Compose (telas, transporte USB/BLE) **não** foi compilado
nesta VM — depende das bibliotecas do Android/Compose, que o Gradle resolve
na primeira compilação. A primeira compilação no Android Studio é o passo
que falta antes de instalar no celular (ver checklist ao vivo abaixo).

```bash
cd valeton-gp5-app
# na primeira vez, aponte o SDK em local.properties:
#   sdk.dir=/caminho/para/Android/Sdk
./gradlew :app:testDebugUnitTest   # testes de unidade (JVM, sem pedal)
./gradlew :app:assembleDebug      # APK em app/build/outputs/apk/debug/
```

> Nota: o `gradlew` (wrapper) não está incluído neste repositório porque não
> foi possível gerá-lo nesta VM — o Gradle precisa de TCP loopback entre o
> cliente e o daemon, e o sandbox desta VM bloqueia conexões TCP do Java
> (`other_tcp` negado; o Gradle falha com `Could not receive a message from
> the daemon`). No Android Studio, importe o projeto e o Studio gera o
> wrapper sozinho; ou rode `gradle wrapper --gradle-version 8.11.1` numa
> máquina normal. O núcleo do protocolo foi testado aqui fora do Gradle
> (ver abaixo).

Para instalar no celular:

```bash
./gradlew :app:installDebug
```

## Como testar com o pedal (checklist ao vivo — ainda não feito)

> Nenhum teste com o pedal de verdade foi feito nesta VM. Antes de usar a
> v1 com o pedal, faça nesta ordem:

1. Ligue o pedal no celular com o cabo OTG. O app deve listar o GP-5 MIDI.
2. Conecte e confira se o firmware é V1.0.6 (a tela mostra o aviso se não for).
3. **Faça o backup** (botão Backup na tela) e confira os 100 arquivos `.prst`.
4. Leia o preset 05 e compare com o app oficial (Foxy 30N, Gain 28,
   Tone Cut 35, VOL 57 — valores vistos em 2026-12-11).
5. Mude o Gain de um amp ao vivo e ouça a mudança; salve e leia de volta.
6. Troque de preset por CC#0 e pelos botões da lista.
7. Teste o BLE: segure o knob PARA para ligar o BT, conecte pelo app e
   repita os passos 4–5. Se o pedal não responder por BLE, use USB-OTG —
   a edição por BLE no GP-5 ainda não foi provada byte a byte (a captura ao
   vivo de 2026-12-11 confirmou o serviço/characteristic, não o framing).
8. Compare um `.prst` exportado pelo app com o exportado pelo Launchpad no
   PC (mesmo preset, mesmos bytes).

## Estrutura

```
app/src/main/java/com/gp5editor/
  protocol/   Crc8, SysexFraming, Preset (488/.prst), Protocol, CcMap, Catalog
  transport/  AndroidMidiTransport (USB + BLE), BleMidiScanner, FakePedal
  data/       CatalogRepository, PresetRepository (backup/restore)
  ui/         App (telas Compose), AmpArt, AmpArtView, MainActivity
app/src/main/assets/
  catalog-gp5.json   209 efeitos / 825 parâmetros (do catalog-gp5.csv)
  strings-ptbr.json  strings de UI em pt-BR
app/src/test/         testes de unidade do protocolo + pedal simulado
```

## O que NÃO está na v1 (próximas iterações)

- Bateria (drum machine) e afinador.
- SnapTone/NAM e IR de usuário (só leitura de lista; importação de IR/SnapTone
  usa comandos proibidos na v1).
- Setlist/músicas, footswitch/EXP, EQ global.
- Atualização de firmware (nunca na v1; só leitura da versão).
- Validação ao vivo do framing BLE byte a byte (chunk/MTU).

## Licenças

- Protocolo reimplementado a partir da SPEC e do comportamento documentado
  pelo OpenGP5 Launchpad (MIT). Nenhum código do VLTN Tone Studio (GPL-3.0)
  foi copiado; nenhum código/asset proprietário da Valeton/Hotone foi copiado.
- Catálogo de efeitos: dados funcionais (nomes, faixas, padrões) extraídos do
  app oficial — sem imagens, fontes, áudios ou firmware.

Ver também: `../valeton-gp5-rea/SPEC.md` e `docs/CHANGELOG.md`.
