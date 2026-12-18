# Roadmap

The project is separated from [Race Logger URN](https://github.com/falcon-ts50/race-logger-urn). Each milestone needs measurable acceptance criteria.

## M0 — software scaffold and MCU smoke test
- [x] Requirements, architecture, BOM and safety requirements drafted.
- [x] **CAN FD mandatory**: selected T-CAN485 + MCP2518FD/ATA6560, documented in ADR 0002.
- [ ] Verify SPI/CS/INT free GPIO and 3,3/5-V compatibility of the real module before ordering.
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

## M2 — passive **CAN FD**, LAB ONLY
- [ ] Identify actual MCP2518FD/ATA6560 module revision and oscillator; confirm voltage and IRQ wiring with an exact schematic.
- [ ] Configure **MCP2518FD Listen Only**, verify reported operation mode and hardware ATA6560 Silent mode if accessible.
- [ ] Confirm the onboard TWAI is not electrically connected to FD traffic and cannot generate error frames.
- [ ] Receive separate laboratory Classical CAN and CAN FD frames, including 12-, 32- and 64-byte payloads.
- [ ] Verify IDE, DLC (raw 0–15), FDF, BRS and ESI preservation and correct DLC-to-byte lengths.
- [ ] Test both nominal arbitration and FD data bit rates within the real **5 Mbit/s ATA6560** physical limit.
- [ ] Stress SPI + microSD concurrently, measure FIFO overruns, loss counters, event timestamps and Bluetooth-preview drops.
- [ ] Confirm no ACK/error frames/transmissions on a known-terminated isolated test bus.
- [ ] No transmit API in the M2 firmware; no connection to real vehicle before [SAFETY.md](SAFETY.md) gates.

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

**Outside the MVP** are active UDS requests, coding or adaptations, real-time transmission onto vehicle CAN, guaranteed access to ABS or transmission data via OBD, and live driver-facing dashboards.
