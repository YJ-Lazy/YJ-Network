#!/usr/bin/env python3
"""Regression tests for Android apksigner report format compatibility."""
import unittest
from central_sign import FINGERPRINT, verify_certificate_report

class CertificateReportTests(unittest.TestCase):
    def verify(self, *lines):
        verify_certificate_report("\n".join(lines), "test.apk")

    def test_legacy_single_signer(self):
        self.verify(f"Signer #1 certificate SHA-256 digest: {FINGERPRINT}")

    def test_scheme_specific_signers(self):
        self.verify(f"V2 Signer: certificate SHA-256 digest: {FINGERPRINT}",
                    f"V3 Signer: certificate SHA-256 digest: {FINGERPRINT.upper()}",
                    f"V3.1 Signer #1: certificate SHA-256 digest: {FINGERPRINT}")

    def test_missing_digest(self):
        with self.assertRaises(ValueError):
            self.verify("Verifies")

    def test_mismatched_digest(self):
        with self.assertRaises(ValueError):
            self.verify(f"V2 Signer: certificate SHA-256 digest: {'0'*64}")

    def test_mixed_signers_are_rejected(self):
        with self.assertRaises(ValueError):
            self.verify(f"Signer #1 certificate SHA-256 digest: {FINGERPRINT}",
                        f"Signer #2 certificate SHA-256 digest: {'1'*64}")

    def test_unrecognized_format_rejected(self):
        with self.assertRaises(ValueError):
            self.verify(f"Signer #1 certificate SHA-256 digest: {FINGERPRINT}",
                        "V2 Signer: certificate SHA-256 digest: unknown")

if __name__ == "__main__":
    unittest.main()
