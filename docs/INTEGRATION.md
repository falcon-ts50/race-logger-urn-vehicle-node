# Phone to desktop integration

The iOS or Android app owns the session. It saves snapshots of the vehicle, venue and layout, a source catalogue, typed observations, events and diagnostics. Users share the original [schema 1 mobile ZIP](../mobile/docs/ARCHIVE-FORMAT.md) after stopping or recovering the session.

## Desktop workflow

1. Select the ZIP in **Recording history → Import phone ZIP** in a build containing [desktop PR 50](https://github.com/falcon-ts50/race-logger-urn/pull/50). The desktop application remains bound to loopback.
2. The importer validates the archive, preserves the ZIP in its mobile library and marks synthetic and interrupted sessions. Reimporting an identical ZIP is idempotent. A different archive with the same session ID cannot replace the original.
3. Select a channel and scrub time. The desktop preserves missing observations, independent channel rates and real units. Route plots require valid paired WGS84 observations. Native phone acceleration includes gravity.

## Reader expansion

A retail diagnostic adapter and the custom passive CAN reader are optional sources. Both feed a phone session. The desktop consumes decoded channels through the same archive contract. The draft URN1 protocol below belongs to the custom reader. Raw CAN frames have no schema 1 mobile payload yet. Adding raw frames will require an explicitly versioned extension.

## Design requirements

- Preserve raw source bytes even if a field is not decoded today.
- No silent substitutions: absent wheel speed, pressure, calibrated G, or position is **unknown**, never 0.
- Distinguish acquisition time, GNSS satellite time, and host reception time.
- Treat zero-speed GNSS and no-fix as separate states.
- Do not extrapolate position across a large acquisition gap without visibly marking uncertainty.
- The phone stores the primary session. A microSD backup can preserve raw frames during transport loss. Record separate source, transport and writer loss counters. Never merge a backup into a phone session without confirmed identity and clock alignment.
- Backward compatibility: `C` is the established Classical CAN-only URN1 format. `F` denotes FDF=1 and records IDE, BRS, ESI, *raw* DLC 0–15, and payload 0–64 bytes (see [PROTOCOL.md](PROTOCOL.md)). Old parsers must explicitly upgrade before consuming `F`.
- Preserve both hardware packet timestamps and host arrival times, and tag frames with their physical CAN interface to avoid mixing separate buses in analysis.
- Java modules should be decoupled from UI and simulator-specific capture sources; adapt into a normalized event stream.
- Firmware build metadata (commit/version), PCB revision, sensor calibration and source provenance must travel with a session.

## Channel mapping

| Stream | Analytic use | Preconditions |
|---|---|---|
| G | Map, velocity, approximate distance, lap markers | Valid fix and uncertainty model |
| I | Longitudinal/lateral acceleration, yaw and G-G | Calibrated orientation; gravity compensation |
| C | Classical CAN frames (up to 8 bytes) | Verified identifier/DBC; preserve original ID and flags |
| F | CAN FD frames (up to 64 bytes) | MCP2518FD receive, DLC mapping, FDF/BRS/ESI and bitrate verification |
| H | Lost-frame and reboot investigation | Source sequence and capture epoch |

The sample under `samples/` contains synthetic values only.
