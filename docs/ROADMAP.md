# Vehicle Node roadmap

The [phone recorder](decisions/0003-phone-recorder.md) is the main product. The desktop, phone and firmware have independent releases.

## 1. Phone recording and desktop handoff

- [x] Local vehicle, venue and layout profiles, one session ID, checkpoints, recovery, ZIP sharing.
- [x] Implement native motion and optional location on iOS and Android for short foreground recordings.
- [x] Verify interoperability with the [desktop importer](https://github.com/falcon-ts50/race-logger-urn/pull/50) using three synthetic archives.
- [ ] Verify on physical devices with and without location permission. Measure rates and clock skew. Check background transitions, low storage and recovery.
- [ ] Calibrate phone orientation, separate gravity, validate turn and acceleration signs.
- [ ] Move long sessions to a bounded streaming writer. Test sustained recording, export and recovery before raising the current limit.

## 2. Readily available adapter

- [ ] Select a retail OBD adapter with an accessible protocol on both platforms. Record the exact hardware, firmware and supported transport.
- [ ] Check standard parameters, initially ECU speed and engine speed, then additional channels. Measure cadence, jitter, freshness and signal meaning independently.
- [ ] Test disconnect and reconnect without changing session ID or stopping motion capture. Require genuine gaps and explicit source events.

## 3. Custom URN reader

- [ ] Verify passive Classical CAN and CAN FD on an isolated bench. Measure useful throughput and loss across the entire path to the phone.
- [ ] Choose BLE or local Wi-Fi from measurements. Verify source clock mapping and reboots before adding decoded channels to a phone session.
- [ ] Check optional raw microSD backup separately. Require identity and clock alignment before recovery from a backup.

## Hardware milestones

The following milestones apply only to the custom reader.

## M0 — software scaffold and MCU smoke test
- [x] Requirements, architecture, BOM and safety requirements drafted.
- [x] **CAN FD mandatory**: selected T-CAN485 + MCP2518FD/ATA6560, documented in ADR 0002.
- [ ] Verify SPI/CS/INT free GPIO and 3,3/5-V compatibility of the real module before ordering.
- [x] Host-side example stream and parser tests prepared.
- [ ] Verify purchased T-CAN485 revision from photographs and schematic.
- [ ] Compile PlatformIO firmware for this exact revision.
- [ ] Flash, inspect USB heartbeat and pair Bluetooth Classic SPP.
- [ ] Record 60 seconds of uninterrupted heartbeat with no unexpected resets.

## M1 — workbench transport and optional peripherals
- [ ] Select conflict-free GPIO/UART/I²C pin assignments from schematic.
- [ ] GNSS fix, accuracy, satellite count, timestamp and measured update frequency.
- [ ] IMU rate, orientation, accelerometer and gyro biases measured.
- [ ] Confirm delivery to a phone without an SD card. Test optional microSD backup with timestamps and overflow counters separately.
- [ ] 30-minute bench transport run. Validate timestamps, recovery and missing-data behavior independently of the 60-second app test.

## M2 — passive **CAN FD**, LAB ONLY
- [ ] Identify actual MCP2518FD/ATA6560 module revision and oscillator; confirm voltage and IRQ wiring with an exact schematic.
- [ ] Configure **MCP2518FD Listen Only**, verify reported operation mode and hardware ATA6560 Silent mode if accessible.
- [ ] Confirm the onboard TWAI is not electrically connected to FD traffic and cannot generate error frames.
- [ ] Receive separate laboratory Classical CAN and CAN FD frames, including 12-, 32- and 64-byte payloads.
- [ ] Verify IDE, DLC (raw 0–15), FDF, BRS and ESI preservation and correct DLC-to-byte lengths.
- [ ] Test both nominal arbitration and FD data bit rates within the real **5 Mbit/s ATA6560** physical limit.
- [ ] Stress the path to the phone with and without SD backup, measuring FIFO overruns, loss counters and latency.
- [ ] Confirm no ACK/error frames/transmissions on a known-terminated isolated test bus.
- [ ] No transmit API in the M2 firmware; no connection to real vehicle before [SAFETY.md](SAFETY.md) gates.

## M3 — gated vehicle stationary experiment
- [ ] Complete [SAFETY.md](SAFETY.md) hardware gate.
- [ ] Validate vehicle-specific wiring/pinout, Gateway behavior and expected traffic.
- [ ] Record only stationary observations; preserve all raw messages for future decoding.

## M4 — Custom reader to phone integration
- [ ] Implement a versioned URN1 reader and map decoded channels to the existing mobile archive contract.
- [ ] Align MCU timestamps to the phone clock and measure drift against GNSS UTC when available.
- [ ] Map GNSS to track view; IMU to calibrated G-G.
- [ ] Preserve missing signals, jumps and resets explicitly.
- [ ] Offline comparison against reproducible fixtures, then hardware captures.

**Outside the MVP** are active UDS requests, coding or adaptations, real-time transmission onto vehicle CAN, guaranteed access to ABS or transmission data via OBD, and live driver-facing dashboards.
