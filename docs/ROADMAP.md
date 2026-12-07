# Roadmap

The project is separated from [Race Logger URN](https://github.com/falcon-ts50/race-logger-urn). Each milestone needs measurable acceptance criteria.

## M0 — software scaffold and MCU smoke test
- [x] Requirements, architecture, BOM and safety requirements drafted.
- [x] Host-side example stream and parser tests prepared.
- [ ] Verify purchased T-CAN485 revision from photographs and schematic.
- [ ] Compile PlatformIO firmware for this exact revision.
- [ ] Flash, inspect USB heartbeat and pair Bluetooth Classic SPP.
- [ ] Record 60 seconds of uninterrupted heartbeat with no unexpected resets.

## M1 — GNSS, IMU and durable capture on workbench
- [ ] Select conflict-free GPIO/UART/I²C pin assignments from schematic.
- [ ] GNSS fix, accuracy, satellite count, timestamp and measured update frequency.
- [ ] IMU rate, orientation, accelerometer and gyro biases measured.
- [ ] microSD append-only capture with monotonic timestamps, overflow/error counters.
- [ ] 30-minute bench run; validate timestamps, recovery and missing-data behavior.

## M2 — passive CAN, LAB ONLY
- [ ] Test TWAI listen-only with independent sender and known payloads.
- [ ] Compare transmitted and captured frames; track dropped frames.
- [ ] Confirm absence of transmitter activity and ACK on lab bus.
- [ ] Ensure there is no remote CAN transmit API in this firmware variant.

## M3 — gated vehicle stationary experiment
- [ ] Complete [SAFETY.md](SAFETY.md) hardware gate.
- [ ] Validate vehicle-specific wiring/pinout, Gateway behavior and expected traffic.
- [ ] Record only stationary observations; preserve all raw messages for future decoding.

## M4 — Java / Race Logger URN integration
- [ ] Implement versioned URN1 reader and recording metadata model.
- [ ] Align MCU monotonic timestamps to GNSS UTC; quantify drift.
- [ ] Map GNSS to track view; IMU to calibrated G-G.
- [ ] Preserve missing signals, jumps and resets explicitly.
- [ ] Offline comparison against reproducible fixtures, then hardware captures.

**Not MVP:** active UDS, coding or adaptations; real-time transmission onto vehicle CAN; claiming direct ABS/DL382 data visibility via OBD; live driver-facing dashboards.
