# URN1 text protocol — Classical CAN + CAN FD extension

**Status:** experimental schema for host-side fixtures and future hardware. **No real CAN FD capture yet.** The current M0 ESP32 firmware emits only heartbeat `H`.

Every record begins with `URN1,<type>,<seq>,<device_us>,...`: monotonically increasing sequence and ESP32 monotonic timestamp in microseconds (new power-on = new epoch). All records are UTF-8 ASCII-compatible, comma-separated without quoted fields. GNSS `G`, IMU `I`, and heartbeat `H` are unchanged.

## Classical CAN — existing `C` (backward compatible)

```text
URN1,C,<seq>,<device_us>,<id_hex>,<ide>,<rtr>,<dlc>,<payload_hex>
```

- `ide`: 0 = 11-bit standard ID (0–0x7FF), 1 = 29-bit extended ID (0–0x1FFFFFFF).
- `rtr`: 0 = data frame; 1 = remote frame (Classic CAN only). A remote frame has no data bytes even if DLC is nonzero.
- `dlc`: 0–8, directly equal to byte length for ordinary Classic CAN frames.
- `payload_hex`: uppercase or lowercase even-length hex; length = DLC × 2 chars for data frames, empty for remote frames.
- No CAN FD fields are silently appended to this legacy record.

## CAN FD — new `F` type

```text
URN1,F,<seq>,<device_us>,<id_hex>,<ide>,<brs>,<esi>,<raw_dlc>,<payload_hex>
```

- **FDF = 1 is implied by record type `F`**; Classic `C` implies FDF = 0.
- `ide` has the same 11-bit/29-bit interpretation as `C`.
- `brs` is 0 or 1 (bit-rate switch).
- `esi` is 0 or 1 (error-state indicator).
- `raw_dlc` is the CAN FD wire DLC code 0–15. **It is not the payload byte count above 8.**
- `payload_hex` holds exactly the original payload bytes, up to 64 bytes (128 hex characters).
- **CAN FD has no RTR frames.** A remote frame must use `C`, never `F`.
- Older host readers that only understand H/G/I/C will reject `F`. Consumers must explicitly upgrade before importing a recording containing CAN FD.

### CAN FD DLC decoding

| Raw DLC | Payload bytes |
|---:|---:|
| 0–8 | Same number |
| 9 | 12 |
| 10 | 16 |
| 11 | 20 |
| 12 | 24 |
| 13 | 32 |
| 14 | 48 |
| 15 | 64 |

Keep `raw_dlc` and the payload independently: do not infer DLC from the number of bytes, or reinterpret a DLC of 15 as 15 bytes. Padding bytes in received FD payloads must be retained.

### Examples (synthetic only)

```text
URN1,C,1,1000000,123,0,0,2,1234
URN1,F,2,1000500,18DAF110,1,1,0,9,00112233445566778899AABB
```

The synthetic `F` example describes a 29-bit CAN FD frame, BRS=1, ESI=0, raw DLC=9, **12 bytes**.

## Design constraints

- Source timestamps are taken at acquisition (prefer hardware receive timestamps when reliable); Bluetooth transport latency must not overwrite them.
- Different capture epochs, time-base discontinuities, missing GNSS fixes and dropped frames must be detectable.
- The phone owns the session. Bluetooth Classic SPP is for bench diagnostics. Optional microSD storage can back up raw frames independently of the phone transport. See [ADR 0003](decisions/0003-phone-recorder.md).
- The physical interface/source must be recorded in session metadata if more than one CAN bus exists.
- CRC/framing and binary records may be introduced by a future version, with explicit migration. Do not silently reinterpret URN1 records.
