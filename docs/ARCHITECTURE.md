# Vehicle Node architecture

## Phone-owned session

The phone starts the session, timestamps receipt, owns local checkpoints and finalizes one mobile archive. [ADR 0003](decisions/0003-phone-recorder.md) defines the three equipment configurations. Only the phone has native input implementations today. Both vehicle paths are planned.

```mermaid
flowchart TD
  IMU["Phone motion"] --> APP["iOS or Android recorder"]
  GPS["Optional phone location"] --> APP
  OBD["Retail OBD adapter"] -.-> APP
  CAN["Classical CAN and CAN FD"] --> MCU["Custom URN reader"]
  MCU -.-> APP
  MCU -.-> SD["Optional raw backup on microSD"]
  APP --> LOCAL["Local session and checkpoints"]
  LOCAL --> ZIP["Shared mobile ZIP"]
  ZIP --> PC["Desktop Race Logger"]
```

The MCU must timestamp frames at acquisition. Keep the hardware clock, phone receipt clock and normalized session time separate. An adapter disconnect must never end the phone session. The mobile app reports source availability and leaves gaps in the affected channels. A backup can only be reconciled after matching session identity, device boot epoch and sequence numbers.

## Custom reader boundaries

| Module | Interface | Development target | Known limits |
|---|---|---|---|
| GNSS | UART/NMEA | 5–10 Hz if available | Real output rate and fix must be measured for purchased BN-880 revision |
| IMU | I²C | 100 Hz | Calibration and bias/drift required |
| CAN FD (required) | External MCP2518FD over SPI + ATA6560 transceiver | Classical CAN and CAN FD, payload 0–64 bytes, Listen Only | Module pinout/power and ESP32 SPI throughput must be verified; physical ATA6560 limit **5 Mbit/s**, controller itself up to 8 Mbit/s |
| Onboard CAN (optional) | Original ESP32 TWAI + T-CAN485 transceiver | Separate **Classic CAN-only** laboratory bus | ESP32 TWAI does **not** support CAN FD; do not connect it to FD traffic |
| Optional backup | microSD | Loss-accounted raw frame log | SD insertion/flush/power-loss testing required |
| Phone transport | BLE or local Wi-Fi | Timestamped source batches | Measure throughput, overflow and reconnect behavior on both OSes |
| Bench diagnostics | Bluetooth Classic SPP | Preview on a PC | Does not establish iPhone support |

## Reader protocol URN1

Text lines use `URN1,<type>,<seq>,<device_us>,...`. Types: H=heartbeat, G=GNSS, I=IMU, **C=Classical CAN**, **F=CAN FD**. `F` denotes FDF=1; `BRS`, `ESI`, DLC and 0–64-byte payload are explicit. Existing `C` rows remain backward compatible. See [PROTOCOL.md](PROTOCOL.md). The URN1 samples in this repository are synthetic.

- Every emitted row has a monotonically increasing sequence within a capture epoch.
- `device_us` is a monotonic timer from the MCU; device reboot creates a new epoch.
- GNSS UTC is stored separately and only when valid. Never use an invalid GNSS fix as a real coordinate.
- IMU acceleration includes gravity until a calibrated orientation/linear-acceleration algorithm has been validated.
- Classical CAN (`C`) retains arbitration ID, IDE/RTR, DLC and original 0–8 bytes.
- CAN FD (`F`) retains arbitration ID, IDE, BRS, ESI, **raw DLC 0–15** and original 0–64 bytes (DLC-to-length mapping is not linear above 8). FDF is implicit in `F`.
- MCP2518FD supports the special Listen Only mode; enable it on a laboratory CAN FD source and verify the actual controller mode before joining any bus.
- The phone owns the saved session. Count bus overruns, transport gaps and optional SD errors separately.
- The onboard TWAI must not see FD frames: it interprets them as errors. Keep the two physical channels separate and avoid parallel attachment to the same FD network.
- Unknown values are unavailable, never silently zero-filled.

Text is initially convenient for introspection. Binary/CRC framing and explicit version migration are future work; the data contract must stay stable enough for a Java importer.

## Proposed firmware modules

`board/`: pin-map, power, RTC/monotonic timer, boot integrity.
`gnss/`: UART parser, timestamps, fix quality, sequence.
`imu/`: I²C readout, calibration metadata and orientation.
`can/`: MCP2518FD SPI/interrupt, FIFO, CAN FD and Classic CAN decoding, BRS/ESI/IDE/DLC, listen-only mode, timestamps, queue/load counters; **lab only**. Native TWAI remains disabled on FD bus.
`storage/`: optional backup writer, error handling, recovery.
`bluetooth/`: SPP read-only stream, reconnect logic.
`protocol/`: URN1 serialization and future schema versions.

A single SPI host may share SCLK/MISO/MOSI with microSD, **only with independently controlled chip selects and verified bus timing/pin mux**. Confirm physical bus ownership and latency before selecting a PCB route.

Do not infer physical wiring from this architecture drawing. See [PINOUT.md](PINOUT.md) and [SAFETY.md](SAFETY.md).
