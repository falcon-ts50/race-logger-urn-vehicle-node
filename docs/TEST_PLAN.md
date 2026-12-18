# Test plan (repeatable bench tests)

## T0 — host-only validation

```bash
python tools/check_stream.py samples/demo.urnlog
python -m unittest discover -s tests -v
```

Expected: known H/G/I/C/**F** records accepted; Classical CAN remains backward compatible, FD raw DLC maps to **0–64 bytes**; malformed BRS/ESI, ID, DLC, numbers and payloads rejected; duplicates/gaps detectable.

Also run `python tools/check_stream.py samples/demo-canfd.urnlog` after the CAN FD protocol fixtures are added.

## T1 — USB-powered ESP32 board only

- [ ] Verify actual PCB model and boot modes.
- [ ] `pio run` and upload complete for the purchased board.
- [ ] USB Serial heartbeat appears once per second with `URN1,H`.
- [ ] Bluetooth Classic SPP pairing exposes `URN-VEHICLE-NODE`.
- [ ] Cross-check 60-second USB and Bluetooth streams for continuity and missing records.
- [ ] Power-cycle produces new capture epoch; host does not treat sequence reset as out-of-order data.

## T2 — GNSS workbench

- [ ] Confirm correct UART voltage level before wiring.
- [ ] Record fix/no-fix transitions and satellite quality.
- [ ] Verify actual rate, latency and position stability over 10 minutes.
- [ ] No-fix positions remain unavailable.

## T3 — IMU workbench

- [ ] Verify I²C and WHO_AM_I, axes and data-ready rate.
- [ ] At rest acceleration magnitude is near local gravity after calibration.
- [ ] Single-axis rotations agree with sensor orientation.
- [ ] Ten-minute acquisition detects overflows, rate jitter and temperature drift.

## T4 — optional microSD backup continuity

- [ ] Verify the phone can start, stop and export without a reader or SD card. An absent card must not prevent ordinary transport.

- [ ] 30-minute recording with expected sequence and source timestamps.
- [ ] Controlled power interruption: detect incomplete final record; retain earlier valid frames.
- [ ] Force queue overload in laboratory: report drops rather than silently discarding records.

## T5 — dedicated laboratory CAN FD network (no vehicle connected)
- [ ] Verify MCP2518FD/ATA6560 module revision, logic/power rails, exposed NSIL/STBY and separate CS/INT.
- [ ] Set nominal arbitration and data phases within proven transceiver and board limits.
- [ ] Check MCU SPI reads under simultaneous microSD writes; detect FIFO overruns.
- [ ] **MCP2518FD Listen Only** verified via operation register; verify ATA6560 hardware Silent where wired.
- [ ] No transmissions, ACK or error frames from the instrument on a laboratory network with independent active nodes.
- [ ] Compare 11-bit/29-bit IDs, FDF, BRS, ESI, raw DLC and original bytes; test 8, 12, 32, 48, 64-byte payloads.
- [ ] Confirm onboard TWAI is **disconnected from FD** and independently test Classic-only behavior when required.
- [ ] Report source loss and Bluetooth transport loss separately under increasing CAN FD load.

## T6 — stationary vehicle only, after safety gate

- [ ] Follow [SAFETY.md](SAFETY.md).
- [ ] Document Gateway visibility and sample cadence.
- [ ] No connection to safety-critical internal buses and no driving validation in an unqualified prototype.
