import hashlib
import json
import tempfile
import unittest
import warnings
import zipfile
from pathlib import Path

from tools.check_mobile_archive import InvalidArchive, validate


def minimal_entries():
    manifest = {
        "format": "urn-mobile-telemetry", "schemaVersion": 1,
        "sessionId": "test-session", "startedAtEpochMillis": 0,
        "recorderPlatform": "IOS", "captureKind": "REAL_VEHICLE", "testFixture": True,
        "status": "COMPLETED", "timeUnit": "us", "scenario": "PHONE_ONLY",
        "metadata": {
            "vehicle": {"id": "car", "name": 'Машина, "тест"'},
            "venue": {"id": "venue", "name": "Тестовый автодром"},
            "layout": {"id": "layout", "venueId": "venue", "name": "Основная"},
        },
        "sources": [{"id": "phone-motion", "kind": "SYNTHETIC_MOTION"}],
    }
    channel = {
        "id": "accel", "sourceId": "phone-motion", "semanticId": "vehicle.acceleration.longitudinal",
        "unit": "m/s2", "stream": "MOTION", "valueKind": "NUMBER",
    }
    diagnostics = {"durationMillis": 100, "sampleCount": 1, "eventCount": 1, "countsByChannel": {"accel": 1}}
    header = "time_us,source_time_us,received_time_us,clock_id,channel_id,source_id,number_value,boolean_value,quality\n"
    return {
        "manifest.json": json.dumps(manifest, ensure_ascii=False).encode(),
        "channels.json": json.dumps([channel]).encode(),
        "motion.csv": (header + "0,0,0,session,accel,phone-motion,1.25,,VALID\n").encode(),
        "location.csv": header.encode(),
        "events.csv": b"time_us,kind,source_id,state,detail\n100000,SESSION_STOPPED,,,test\n",
        "diagnostics.json": json.dumps(diagnostics).encode(),
        "README.txt": b"Synthetic test fixture. No device measurements.",
    }


class MobileArchiveValidationTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.path = Path(self.temporary.name) / "test.zip"

    def write(self, entries, duplicate=None):
        entries = dict(entries)
        if "checksums.sha256" not in entries:
            entries["checksums.sha256"] = "".join(
                hashlib.sha256(data).hexdigest() + "  " + name + "\n" for name, data in entries.items()
            ).encode()
        with zipfile.ZipFile(self.path, "w", zipfile.ZIP_DEFLATED) as archive:
            for name, data in entries.items():
                archive.writestr(name, data)
            if duplicate:
                with warnings.catch_warnings():
                    warnings.simplefilter("ignore", UserWarning)
                    archive.writestr(duplicate, entries[duplicate])

    def test_reads_standard_zip_and_unicode_metadata(self):
        self.write(minimal_entries())
        result = validate(self.path)
        self.assertEqual(1, result["samples"])
        self.assertTrue(result["testFixture"])

    def test_rejects_empty_car_name_even_with_valid_checksums(self):
        entries = minimal_entries()
        manifest = json.loads(entries["manifest.json"])
        manifest["metadata"]["vehicle"]["name"] = "  "
        entries["manifest.json"] = json.dumps(manifest).encode()
        self.write(entries)
        with self.assertRaisesRegex(InvalidArchive, "vehicle name"):
            validate(self.path)

    def test_rejects_tampering_with_otherwise_valid_zip_crc(self):
        entries = minimal_entries()
        self.write(entries)
        with zipfile.ZipFile(self.path) as archive:
            entries["checksums.sha256"] = archive.read("checksums.sha256")
        entries["README.txt"] = b"Modified independently of the checksum table"
        self.write(entries)
        with self.assertRaisesRegex(InvalidArchive, "SHA-256 mismatch"):
            validate(self.path)

    def test_rejects_duplicate_zip_members(self):
        self.write(minimal_entries(), duplicate="manifest.json")
        with self.assertRaisesRegex(InvalidArchive, "Duplicate ZIP"):
            validate(self.path)

    def test_rejects_unknown_file_paths_without_extracting(self):
        entries = minimal_entries()
        entries["../profiles.json"] = b"{}"
        self.write(entries)
        with self.assertRaisesRegex(InvalidArchive, "unsafe path"):
            validate(self.path)

    def test_rejects_nonfinite_csv_number(self):
        entries = minimal_entries()
        entries["motion.csv"] = entries["motion.csv"].replace(b"1.25", b"NaN")
        self.write(entries)
        with self.assertRaisesRegex(InvalidArchive, "Non-finite"):
            validate(self.path)

    def test_rejects_sample_from_a_different_source(self):
        entries = minimal_entries()
        entries["motion.csv"] = entries["motion.csv"].replace(b"phone-motion", b"unknown")
        self.write(entries)
        with self.assertRaisesRegex(InvalidArchive, "source/stream mismatch"):
            validate(self.path)

    def test_rejects_event_count_disagreement(self):
        entries = minimal_entries()
        diagnostics = json.loads(entries["diagnostics.json"])
        diagnostics["eventCount"] = 2
        entries["diagnostics.json"] = json.dumps(diagnostics).encode()
        self.write(entries)
        with self.assertRaisesRegex(InvalidArchive, "Event count"):
            validate(self.path)

    def test_malformed_manifest_root_is_a_reportable_validation_error(self):
        entries = minimal_entries()
        entries["manifest.json"] = b"[]"
        self.write(entries)
        with self.assertRaisesRegex(InvalidArchive, "Manifest must be a JSON object"):
            validate(self.path)

    def test_malformed_diagnostics_root_is_a_reportable_validation_error(self):
        entries = minimal_entries()
        entries["diagnostics.json"] = b"[]"
        self.write(entries)
        with self.assertRaisesRegex(InvalidArchive, "Diagnostics must be a JSON object"):
            validate(self.path)


if __name__ == "__main__":
    unittest.main()
