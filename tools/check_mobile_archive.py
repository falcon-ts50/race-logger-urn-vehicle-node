#!/usr/bin/env python3
"""Independently validate URN mobile schema 1 with Python's ZIP/CSV/JSON/hash readers.

This checks interchange files; it does not import them into the desktop application or
confirm any physical sensor/adapter performance. Files are read without extraction.
"""

from __future__ import annotations

import argparse
import collections
import csv
import hashlib
import io
import json
import math
import re
import sys
import zipfile
from pathlib import Path


class InvalidArchive(ValueError):
    pass


REQUIRED = {
    "manifest.json", "channels.json", "motion.csv", "location.csv", "events.csv",
    "diagnostics.json", "checksums.sha256", "README.txt",
}
SAMPLE_HEADER = [
    "time_us", "source_time_us", "received_time_us", "clock_id", "channel_id",
    "source_id", "number_value", "boolean_value", "quality",
]
EVENT_HEADER = ["time_us", "kind", "source_id", "state", "detail"]
STREAM_FILES = {"MOTION": "motion.csv", "LOCATION": "location.csv", "VEHICLE": "vehicle.csv"}
MAX_BYTES = 64 * 1024 * 1024


def require(condition: bool, message: str) -> None:
    if not condition:
        raise InvalidArchive(message)


def _object(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, f"Duplicate JSON key: {key}")
        result[key] = value
    return result


def _nonfinite(value):
    raise InvalidArchive(f"Non-finite JSON value: {value}")


def _json(data: bytes):
    return json.loads(data.decode("utf-8"), object_pairs_hook=_object, parse_constant=_nonfinite)


def _rows(data: bytes, header: list[str], filename: str):
    reader = csv.DictReader(io.StringIO(data.decode("utf-8"), newline=""))
    require(reader.fieldnames == header, f"Unexpected CSV header in {filename}")
    for row in reader:
        require(None not in row and all(v is not None for v in row.values()),
                f"Malformed CSV row in {filename}")
        yield row


def _integer(value, description: str) -> int:
    if isinstance(value, str):
        require(re.fullmatch(r"[0-9]+", value) is not None, f"Invalid {description}")
        return int(value)
    require(type(value) is int and value >= 0, f"Invalid {description}")
    return value


def _name(value, description: str):
    require(isinstance(value, str) and bool(value.strip()), f"Missing {description}")
    require(len(value.encode("utf-16-le")) // 2 <= 128, f"Overlong {description}")
    require(not any(ord(c) < 32 or 127 <= ord(c) <= 159 for c in value), f"Invalid {description}")


def validate(path: Path) -> dict:
    with zipfile.ZipFile(path) as archive:
        infos = archive.infolist()
        names = [entry.filename for entry in infos]
        require(len(names) == len(set(names)), "Duplicate ZIP entry")
        require(REQUIRED <= set(names), "Missing required archive entries")
        require(set(names) <= REQUIRED | {"vehicle.csv"}, "Unexpected archive entry or unsafe path")
        require(sum(entry.file_size for entry in infos) <= MAX_BYTES, "Archive exceeds M0 validation limit")
        require(all(not entry.is_dir() and not entry.flag_bits & 1 for entry in infos),
                "Directory or encrypted entry is not supported")
        # zipfile verifies CRC-32 while reading, independently of the Kotlin writer.
        entries = {entry.filename: archive.read(entry) for entry in infos}

    expected_hashes = {}
    for line in entries["checksums.sha256"].decode("ascii").splitlines():
        match = re.fullmatch(r"([0-9a-f]{64})  ([A-Za-z0-9._-]+)", line)
        require(match is not None, "Malformed checksum line")
        digest, filename = match.groups()
        require(filename not in expected_hashes, "Duplicate checksum entry")
        expected_hashes[filename] = digest
    require(set(expected_hashes) == set(entries) - {"checksums.sha256"}, "Incomplete checksum coverage")
    for filename, digest in expected_hashes.items():
        require(hashlib.sha256(entries[filename]).hexdigest() == digest, f"SHA-256 mismatch: {filename}")

    manifest = _json(entries["manifest.json"])
    require(isinstance(manifest, dict), "Manifest must be a JSON object")
    require(manifest.get("format") == "urn-mobile-telemetry" and type(manifest.get("schemaVersion")) is int
            and manifest.get("schemaVersion") == 1,
            "Unsupported mobile archive format/version")
    require(manifest.get("status") in {"COMPLETED", "INTERRUPTED"}, "Archive is not finalized")
    require(manifest.get("recorderPlatform") in {"IOS", "ANDROID"}, "Missing recorder platform")
    require(manifest.get("captureKind") == "REAL_VEHICLE", "Unexpected capture kind")
    require(type(manifest.get("testFixture")) is bool, "Missing explicit testFixture flag")
    require(manifest.get("timeUnit") == "us", "Unexpected time unit")
    _name(manifest.get("sessionId"), "session ID")
    _integer(manifest.get("startedAtEpochMillis"), "start time")
    metadata = manifest.get("metadata", {})
    require(isinstance(metadata, dict), "Metadata must be a JSON object")
    for kind in ("vehicle", "venue", "layout"):
        profile = metadata.get(kind, {})
        require(isinstance(profile, dict), f"{kind} profile must be a JSON object")
        _name(profile.get("id"), f"{kind} ID")
        _name(profile.get("name"), f"{kind} name")
    require(metadata["layout"].get("venueId") == metadata["venue"]["id"], "Layout/venue mismatch")
    source_list = manifest.get("sources", [])
    require(isinstance(source_list, list) and all(isinstance(s, dict) for s in source_list),
            "Sources must be an array of objects")
    sources = {source["id"]: source for source in source_list}
    require(bool(sources) and len(sources) == len(source_list), "Missing or duplicate sources")

    definitions = _json(entries["channels.json"])
    require(isinstance(definitions, list), "Expected channel array")
    require(all(isinstance(channel, dict) for channel in definitions), "Channels must be objects")
    channels = {channel["id"]: channel for channel in definitions}
    require(bool(channels) and len(channels) == len(definitions), "Missing or duplicate channels")
    for channel in definitions:
        require(channel.get("sourceId") in sources, "Unknown channel source")
        require(channel.get("stream") in STREAM_FILES, "Unknown channel stream")
        require(channel.get("valueKind") in {"NUMBER", "BOOLEAN"}, "Unknown channel type")
        _name(channel.get("semanticId"), "channel semantic ID")
        _name(channel.get("unit"), "channel unit")
    has_vehicle = any(channel["stream"] == "VEHICLE" for channel in definitions)
    require(("vehicle.csv" in entries) == has_vehicle, "Vehicle stream declaration mismatch")
    diagnostics = _json(entries["diagnostics.json"])
    require(isinstance(diagnostics, dict), "Diagnostics must be a JSON object")
    duration_us = _integer(diagnostics.get("durationMillis"), "duration") * 1000
    counts = collections.Counter()
    last_times = {}
    for stream, filename in STREAM_FILES.items():
        if filename not in entries:
            continue
        for row in _rows(entries[filename], SAMPLE_HEADER, filename):
            channel = channels.get(row["channel_id"])
            require(channel is not None, "Unknown sample channel")
            require(channel["sourceId"] == row["source_id"] and channel["stream"] == stream,
                    "Sample source/stream mismatch")
            timestamp = _integer(row["time_us"], "sample time")
            _integer(row["source_time_us"], "source time")
            _integer(row["received_time_us"], "receipt time")
            require(last_times.get(row["channel_id"], 0) <= timestamp <= duration_us,
                    "Sample timestamp outside session or out of order")
            last_times[row["channel_id"]] = timestamp
            require(bool(row["clock_id"]), "Missing sample clock")
            require(row["quality"] in {"VALID", "INVALID", "STALE", "NEEDS_CALIBRATION"}, "Unknown sample quality")
            if channel["valueKind"] == "NUMBER":
                require(bool(row["number_value"]) and row["boolean_value"] == "", "Numeric sample type mismatch")
                require(math.isfinite(float(row["number_value"])), "Non-finite numeric sample")
            else:
                require(row["number_value"] == "" and row["boolean_value"] in {"true", "false"},
                        "Boolean sample type mismatch")
            if (manifest["testFixture"] and manifest.get("scenario") in {"PARTIAL_ADAPTER", "EXTENDED_ADAPTER"}
                    and row["source_id"] == "vehicle-adapter"):
                require(not 20_000_000 <= timestamp < 30_000_000, "Synthetic adapter gap was filled")
            counts[row["channel_id"]] += 1

    events = list(_rows(entries["events.csv"], EVENT_HEADER, "events.csv"))
    for event in events:
        require(_integer(event["time_us"], "event time") <= duration_us, "Event exceeds session")
        require(not event["source_id"] or event["source_id"] in sources, "Unknown event source")
    require(dict(counts) == diagnostics.get("countsByChannel"), "Channel sample counts do not match")
    require(sum(counts.values()) == _integer(diagnostics.get("sampleCount"), "sample count"),
            "Total sample count does not match")
    require(len(events) == _integer(diagnostics.get("eventCount"), "event count"), "Event count does not match")
    entries["README.txt"].decode("utf-8")
    return {"file": str(path), "session": manifest["sessionId"], "testFixture": manifest["testFixture"],
            "status": manifest["status"], "channels": len(channels), "samples": sum(counts.values()),
            "durationSeconds": duration_us / 1_000_000}


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archives", nargs="+", type=Path)
    args = parser.parse_args(argv)
    failures = 0
    for path in args.archives:
        try:
            print(json.dumps(validate(path), ensure_ascii=False))
        except (ValueError, KeyError, TypeError, OSError, UnicodeError, zipfile.BadZipFile) as error:
            failures += 1
            print(f"INVALID {path}: {error}", file=sys.stderr)
    return 1 if failures else 0


if __name__ == "__main__":
    raise SystemExit(main())
