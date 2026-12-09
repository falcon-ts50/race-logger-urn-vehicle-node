#!/usr/bin/env python3
"""Validate text URN1 fixtures / captured streams (not the final production format)."""
from __future__ import annotations

import argparse
import collections
import math
from dataclasses import dataclass
from pathlib import Path


class FormatError(ValueError):
    pass


# Raw CAN FD DLC -> physical payload byte count, ISO 11898-1.
# Codes above 8 are NOT equal to the number of bytes.
CAN_FD_DLC_LENGTHS = tuple(range(9)) + (12, 16, 20, 24, 32, 48, 64)


@dataclass(frozen=True)
class ParsedStream:
    counts: dict[str, int]
    records: int
    lost_sequences: int
    first_device_us: int | None
    last_device_us: int | None


def require_float(value: str, what: str) -> float:
    try:
        parsed = float(value)
    except ValueError as exc:
        raise FormatError(f"invalid {what}") from exc
    if not math.isfinite(parsed):
        raise FormatError(f"non-finite {what}")
    return parsed


def read_stream(lines: list[str] | tuple[str, ...]) -> ParsedStream:
    counts: collections.Counter[str] = collections.Counter()
    previous_seq: int | None = None
    previous_time: int | None = None
    first_time: int | None = None
    lost = 0
    for number, line in enumerate(lines, start=1):
        if not line or line.isspace():
            continue
        try:
            record = line.strip().split(",")
            if len(record) < 5 or record[0] != "URN1":
                raise FormatError("missing URN1 prefix or fields")
            kind = record[1]
            if kind not in {"H", "G", "I", "C", "F"}:
                raise FormatError(f"unknown record type {kind!r}")
            seq = int(record[2])
            device_us = int(record[3])
            if seq < 0 or device_us < 0:
                raise FormatError("negative sequence/time")
            if previous_seq is not None:
                if seq <= previous_seq:
                    raise FormatError("non-monotonic sequence; new boot epoch required")
                lost += seq - previous_seq - 1
                if device_us < previous_time:
                    raise FormatError("non-monotonic device time")
            if kind == "H":
                if len(record) != 5 or not record[4]:
                    raise FormatError("invalid heartbeat")
            elif kind == "G":
                if len(record) != 10:
                    raise FormatError("invalid GNSS fields")
                lat = require_float(record[4], "latitude")
                lon = require_float(record[5], "longitude")
                speed = require_float(record[6], "speed")
                require_float(record[7], "course")
                quality, sats = int(record[8]), int(record[9])
                if abs(lat) > 90 or abs(lon) > 180 or speed < 0 or quality < 0 or sats < 0:
                    raise FormatError("GNSS value out of range")
            elif kind == "I":
                if len(record) != 10:
                    raise FormatError("invalid IMU fields")
                for index in range(4, 10):
                    require_float(record[index], "IMU reading")
            elif kind in {"C", "F"}:
                if len(record) != (9 if kind == "C" else 10):
                    raise FormatError("invalid CAN fields")
                if not record[4] or len(record[4]) > 8:
                    raise FormatError("invalid CAN ID")
                identifier = int(record[4], 16)
                extended = int(record[5])
                if extended not in (0, 1):
                    raise FormatError("CAN IDE must be 0/1")
                if identifier > (0x1FFFFFFF if extended else 0x7FF) or identifier < 0:
                    raise FormatError("CAN ID out of range")
                if kind == "C":
                    rtr, dlc = map(int, record[6:8])
                    if rtr not in (0, 1):
                        raise FormatError("CAN RTR must be 0/1")
                    if not (0 <= dlc <= 8):
                        raise FormatError("CAN 2.0 payload has 0..8 bytes")
                    payload_hex = record[8]
                    expected_bytes = 0 if rtr else dlc
                else:
                    # FDF=1 is encoded by the F record type; RTR is invalid for CAN FD.
                    brs, esi, raw_dlc = map(int, record[6:9])
                    if brs not in (0, 1) or esi not in (0, 1):
                        raise FormatError("CAN FD BRS/ESI must be 0/1")
                    if not (0 <= raw_dlc <= 15):
                        raise FormatError("CAN FD DLC must be 0..15")
                    payload_hex = record[9]
                    expected_bytes = CAN_FD_DLC_LENGTHS[raw_dlc]
                if len(payload_hex) != 2 * expected_bytes:
                    raise FormatError("CAN DLC/data mismatch")
                try:
                    bytes.fromhex(payload_hex)
                except ValueError as exc:
                    raise FormatError("CAN data is not hex") from exc
            counts[kind] += 1
            first_time = device_us if first_time is None else first_time
            previous_seq, previous_time = seq, device_us
        except (ValueError, TypeError) as exc:
            raise FormatError(f"line {number}: {exc}") from exc
    return ParsedStream(dict(counts), sum(counts.values()), lost, first_time, previous_time)


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("file", type=Path, help="URN1 text recording")
    args = p.parse_args()
    result = read_stream(args.file.read_text(encoding="utf-8").splitlines())
    print(f"records={result.records} missing_seq={result.lost_sequences} types={result.counts}")
    if result.first_device_us is not None:
        print(f"duration_device_s={(result.last_device_us-result.first_device_us)/1_000_000:.3f}")


if __name__ == "__main__":
    main()
