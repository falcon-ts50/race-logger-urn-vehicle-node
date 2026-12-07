# Architecture / Vehicle Node MVP

## Data flow

```mermaid
flowchart TD
  GPS[BN-880 GNSS, UART] --> MCU[ESP32 / LILYGO T-CAN485]
  IMU[GY-521 MPU6050, I2C] --> MCU
  CAN[Lab CAN network] -->|TWAI listen-only| MCU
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
| CAN | ESP32 TWAI + board transceiver | Original bus rate in listen-only mode | Classic CAN only; access through Audi Gateway may yield no useful broadcast frames |
| Storage | microSD | Continuous loss-accounted append | SD insertion/flush/power-loss testing required |
| Transport | Bluetooth Classic SPP | Preview / diagnostics | Best-effort; do not make BT an authoritative capture source |

## Frame schema: URN1 draft

Text lines use `URN1,<type>,<seq>,<device_us>,...`. Types: H=heartbeat, G=GNSS, I=IMU, C=CAN. The checked-in sample is entirely **synthetic** and used to test a host parser.

- Every emitted row has a monotonically increasing sequence within a capture epoch.
- `device_us` is a monotonic timer from the MCU; device reboot creates a new epoch.
- GNSS UTC is stored separately and only when valid. Never use an invalid GNSS fix as a real coordinate.
- IMU acceleration includes gravity until a calibrated orientation/linear-acceleration algorithm has been validated.
- Raw CAN records retain arbitration ID, DLC, flags, and original 0–8 bytes.
- Unknown values are unavailable, never silently zero-filled.

Text is initially convenient for introspection. Binary/CRC framing and explicit version migration are future work; the data contract must stay stable enough for a Java importer.

## Proposed firmware modules

`board/`: pin-map, power, RTC/monotonic timer, boot integrity.
`gnss/`: UART parser, timestamps, fix quality, sequence.
`imu/`: I²C readout, calibration metadata and orientation.
`can/`: listen-only receive and drop counters (lab only at MVP).
`storage/`: buffered SD writer, error handling, recovery.
`bluetooth/`: SPP read-only stream, reconnect logic.
`protocol/`: URN1 serialization and future schema versions.

Do not infer physical wiring from this architecture drawing. See [PINOUT.md](PINOUT.md) and [SAFETY.md](SAFETY.md).
