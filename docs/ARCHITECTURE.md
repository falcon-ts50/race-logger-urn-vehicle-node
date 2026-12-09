# Architecture / Vehicle Node MVP

## Data flow

```mermaid
flowchart TD
  GPS[BN-880 GNSS, UART] --> MCU[ESP32 / LILYGO T-CAN485]
  IMU[GY-521 MPU6050, I2C] --> MCU
  CANFD[Lab CAN FD / Classical CAN] -->|ATA6560 CAN H/L| MCP[MCP2518FD, Listen Only]
  MCP -->|SPI + INT| MCU
  CLASSIC[Optional separate Classic CAN bench] -.->|ESP32 TWAI, classic only| MCU
  MCU --> SD[microSD primary capture]
  MCU -->|Bluetooth Classic SPP preview| HOST[PC]
  SD --> IMPORT[Race Logger URN importer]
  HOST --> IMPORT
  IMPORT --> UI[Track map / G-G / time series]
```

The firmware must capture **source timestamps at acquisition**, not when data reaches the PC. The SD capture is authoritative; live Bluetooth may be delayed or disconnected.

## Boundaries

| Module | Interface | Development target | Known limits |
|---|---|---|---|
| GNSS | UART/NMEA | 5–10 Hz if available | Real output rate and fix must be measured for purchased BN-880 revision |
| IMU | I²C | 100 Hz | Calibration and bias/drift required |
| CAN FD (required) | External MCP2518FD over SPI + ATA6560 transceiver | Classical CAN and CAN FD, payload 0–64 bytes, Listen Only | Module pinout/power and ESP32 SPI throughput must be verified; physical ATA6560 limit **5 Mbit/s**, controller itself up to 8 Mbit/s |
| Onboard CAN (optional) | Original ESP32 TWAI + T-CAN485 transceiver | Separate **Classic CAN-only** laboratory bus | ESP32 TWAI does **not** support CAN FD; do not connect it to FD traffic |
| Storage | microSD | Continuous loss-accounted append | SD insertion/flush/power-loss testing required |
| Transport | Bluetooth Classic SPP | Preview / diagnostics | Best-effort; do not make BT an authoritative capture source |

## Frame schema: URN1 draft

Text lines use `URN1,<type>,<seq>,<device_us>,...`. Types: H=heartbeat, G=GNSS, I=IMU, **C=Classical CAN**, **F=CAN FD**. `F` denotes FDF=1; `BRS`, `ESI`, DLC and 0–64-byte payload are explicit. Existing `C` rows remain backward compatible. See [PROTOCOL.md](PROTOCOL.md). All samples are **synthetic**.

- Every emitted row has a monotonically increasing sequence within a capture epoch.
- `device_us` is a monotonic timer from the MCU; device reboot creates a new epoch.
- GNSS UTC is stored separately and only when valid. Never use an invalid GNSS fix as a real coordinate.
- IMU acceleration includes gravity until a calibrated orientation/linear-acceleration algorithm has been validated.
- Classical CAN (`C`) retains arbitration ID, IDE/RTR, DLC and original 0–8 bytes.
- CAN FD (`F`) retains arbitration ID, IDE, BRS, ESI, **raw DLC 0–15** and original 0–64 bytes (DLC-to-length mapping is not linear above 8). FDF is implicit in `F`.
- MCP2518FD supports the special Listen Only mode; enable it on a laboratory CAN FD source and verify the actual controller mode before joining any bus.
- SD capture is authoritative; at CAN FD load Bluetooth Classic SPP may drop preview messages. Report source and transport drops separately.
- The onboard TWAI must not see FD frames: it interprets them as errors. Keep the two physical channels separate and avoid parallel attachment to the same FD network.
- Unknown values are unavailable, never silently zero-filled.

Text is initially convenient for introspection. Binary/CRC framing and explicit version migration are future work; the data contract must stay stable enough for a Java importer.

## Proposed firmware modules

`board/`: pin-map, power, RTC/monotonic timer, boot integrity.
`gnss/`: UART parser, timestamps, fix quality, sequence.
`imu/`: I²C readout, calibration metadata and orientation.
`can/`: MCP2518FD SPI/interrupt, FIFO, CAN FD and Classic CAN decoding, BRS/ESI/IDE/DLC, listen-only mode, timestamps, queue/load counters; **lab only**. Native TWAI remains disabled on FD bus.
`storage/`: buffered SD writer, error handling, recovery.
`bluetooth/`: SPP read-only stream, reconnect logic.
`protocol/`: URN1 serialization and future schema versions.

A single SPI host may share SCLK/MISO/MOSI with microSD, **only with independently controlled chip selects and verified bus timing/pin mux**. Confirm physical bus ownership and latency before selecting a PCB route.

Do not infer physical wiring from this architecture drawing. See [PINOUT.md](PINOUT.md) and [SAFETY.md](SAFETY.md).
