import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
from check_stream import FormatError, read_stream


class StreamTest(unittest.TestCase):
    def test_fixture(self):
        data = (Path(__file__).resolve().parents[1] / "samples" / "demo.urnlog").read_text().splitlines()
        report = read_stream(data)
        self.assertEqual(report.records, 5)
        self.assertEqual(report.counts, {"H": 2, "G": 1, "I": 1, "C": 1})
        self.assertEqual(report.lost_sequences, 0)
        self.assertEqual(report.last_device_us - report.first_device_us, 1_000_000)

    def test_sequence_gap(self):
        report = read_stream(["URN1,H,1,1000,ok", "URN1,H,4,2000,ok"])
        self.assertEqual(report.lost_sequences, 2)

    def test_bad_can_length(self):
        with self.assertRaisesRegex(FormatError, "DLC/data mismatch"):
            read_stream(["URN1,C,1,1000,123,0,0,8,0123"])

    def test_bad_id(self):
        with self.assertRaisesRegex(FormatError, "CAN ID out of range"):
            read_stream(["URN1,C,1,1000,800,0,0,1,00"])

    def test_time_reversal(self):
        with self.assertRaisesRegex(FormatError, "non-monotonic device time"):
            read_stream(["URN1,H,1,2000,ok", "URN1,H,2,1000,ok"])

    def test_missing_fix_allowed_but_not_usable_location(self):
        report = read_stream(["URN1,G,1,1000,0,0,0,0,0,0"])
        self.assertEqual(report.counts["G"], 1)

    def test_bad_imu(self):
        with self.assertRaisesRegex(FormatError, "non-finite"):
            read_stream(["URN1,I,1,1000,nan,0,0,0,0,0"])


    def test_can_fd_fixture(self):
        data = (Path(__file__).resolve().parents[1] / "samples" / "demo-canfd.urnlog").read_text().splitlines()
        report = read_stream(data)
        self.assertEqual(report.records, 5)
        self.assertEqual(report.counts, {"H": 2, "C": 1, "F": 2})
        self.assertEqual(report.lost_sequences, 0)
        self.assertEqual(report.last_device_us - report.first_device_us, 1_000_000)

    def test_can_fd_all_dlc_codes(self):
        lengths = [*range(9), 12, 16, 20, 24, 32, 48, 64]
        rows = [
            f"URN1,F,{i},{i * 100},123,0,1,0,{i}," + "A5" * length
            for i, length in enumerate(lengths)
        ]
        self.assertEqual(read_stream(rows).counts["F"], 16)

    def test_can_fd_64_byte_frame(self):
        data = "AB" * 64
        report = read_stream([f"URN1,F,0,1000,18DAF110,1,1,1,15,{data}"])
        self.assertEqual(report.counts["F"], 1)

    def test_can_fd_12_byte_code_not_9_bytes(self):
        with self.assertRaisesRegex(FormatError, "CAN DLC/data mismatch"):
            read_stream(["URN1,F,0,1000,123,0,1,0,9," + "AB" * 9])

    def test_can_fd_invalid_flags(self):
        for brs, esi in [(-1, 0), (0, 2), (3, 1)]:
            with self.subTest(brs=brs, esi=esi), self.assertRaisesRegex(FormatError, "BRS/ESI"):
                read_stream([f"URN1,F,0,1000,123,0,{brs},{esi},0,"])

    def test_can_fd_invalid_dlc(self):
        for dlc in (-1, 16):
            with self.subTest(dlc=dlc), self.assertRaisesRegex(FormatError, "CAN FD DLC"):
                read_stream([f"URN1,F,0,1000,123,0,0,0,{dlc},"])

    def test_can_fd_no_rtr_field(self):
        # An RTR field would make an 11-field row, not the 10-field FD format.
        with self.assertRaisesRegex(FormatError, "invalid CAN fields"):
            read_stream(["URN1,F,0,1000,123,0,1,0,0,0,"])

    def test_can_fd_rejects_bad_extended_id(self):
        with self.assertRaisesRegex(FormatError, "CAN ID out of range"):
            read_stream(["URN1,F,0,1000,20000000,1,0,0,0,"])

    def test_can_fd_rejects_bad_hex(self):
        with self.assertRaisesRegex(FormatError, "CAN data is not hex"):
            read_stream(["URN1,F,0,1000,123,0,0,0,1,GG"])

if __name__ == "__main__":
    unittest.main()
