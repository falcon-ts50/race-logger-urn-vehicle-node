# Integration contract: Vehicle Node -> Race Logger URN

Independent repositories and release cycles. The Node produces source observations; the Java application owns import, processing, lap segmentation and visualization.

## Logical pipeline

```text
VehicleNodeSource (MCU monotonic timestamps)
  -> immutable raw URN1 source log
  -> strict streaming validation (schema, limits, epoch/sequence)
  -> per-channel GNSS / IMU / CAN timelines
  -> clock alignment + quality flags
  -> derived distance, velocity, G-G, turns/laps
  -> existing Race Logger URN analysis views
```

## Design requirements

- Preserve raw source bytes even if a field is not decoded today.
- No silent substitutions: absent wheel speed, pressure, calibrated G, or position is **unknown**, never 0.
- Distinguish acquisition time, GNSS satellite time, and host reception time.
- Treat zero-speed GNSS and no-fix as separate states.
- Do not extrapolate position across a large acquisition gap without visibly marking uncertainty.
- The import should be offline-first from microSD; Bluetooth SPP on Windows can be a COM-port stream and on Linux RFCOMM.
- Java modules should be decoupled from UI and simulator-specific capture sources; adapt into a normalized event stream.
- Firmware build metadata (commit/version), PCB revision, sensor calibration and source provenance must travel with a session.

## Channel mapping

| Stream | Analytic use | Preconditions |
|---|---|---|
| G | Map, velocity, approximate distance, lap markers | Valid fix and uncertainty model |
| I | Longitudinal/lateral acceleration, yaw and G-G | Calibrated orientation; gravity compensation |
| C | OEM signals where known; raw diagnostic traces | Verified ID/DBC or well-defined UDS response |
| H | Lost-frame and reboot investigation | Source sequence and capture epoch |

The sample under `samples/` contains synthetic values only.
