# Test plan (repeatable bench tests)

## T0 — host-only validation

```bash
python tools/check_stream.py samples/demo.urnlog
python -m unittest discover -s tests -v
```

Expected: known H/G/I/C records accepted, malformed numbers and CAN payloads rejected, duplicates/gaps detectable.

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

## T4 — microSD continuity

- [ ] 30-minute recording with expected sequence and source timestamps.
- [ ] Controlled power interruption: detect incomplete final record; retain earlier valid frames.
- [ ] Force queue overload in laboratory: report drops rather than silently discarding records.

## T5 — dedicated laboratory CAN network

- [ ] Known frames and termination configuration.
- [ ] TWAI listen-only verified: absolutely no transmit/ACK.
- [ ] Compare IDs, DLCs, data bytes and loss count under increasing load.

## T6 — stationary vehicle only, after safety gate

- [ ] Follow [SAFETY.md](SAFETY.md).
- [ ] Document Gateway visibility and sample cadence.
- [ ] No connection to safety-critical internal buses and no driving validation in an unqualified prototype.
