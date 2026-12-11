# CHANGELOG — GP-5 Editor

## [1.0.0] — 2026-12-11 (v1, MVP)

- Projeto Android (Kotlin + Compose, minSdk 26, pt-BR fixo por escolha do
  usuário, nunca segue o idioma do pedal).
- Protocolo SysEx do GP-5 reimplementado: framing nibble, CRC-8 (0x07),
  quadros de 19 bytes, ACK + retry, comandos 0x11/0x12, comandos proibidos
  bloqueados antes do envio.
- Preset: decode/encode da mensagem de 488 bytes e do arquivo .prst de
  507 bytes (com CRC), preset em branco, validação antes de escrever.
- Transportes: USB-MIDI e BLE-MIDI via Android MidiManager; pedal simulado
  (FakePedal) para modo demonstração e testes.
- Mapa CC ao vivo (2026-12-11): CC#0 seleção direta, CC#22/23 bank ±10,
  CC#29/30 setlist; CC#24/25 e CC#48–57 sem efeito (SysEx para presets/blocos).
- BLE confirmado ao vivo: serviço 03b80e5a-… e characteristic 7772e5db-…
  (NOTIFY, READ, WRITE NO RESPONSE).
- UI: lista de 100 presets, editor de cadeia com 10 blocos, sliders/toggles
  por parâmetro, lista de amps com ilustração do amp original modelado,
  backup dos 100 presets em .prst antes da primeira escrita.
- Testes de unidade do protocolo (JVM) + fim a fim contra o pedal simulado.
- Não testado com o pedal de verdade (ver README — checklist ao vivo).
