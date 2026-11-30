#!/usr/bin/env python3
import unittest
from pathlib import Path
import verify_module_manifest as verify


class VerifyModuleManifestTest(unittest.TestCase):
  def test_module_manifest_declares_listener_and_media_permissions(self):
    self.assertEqual(0, verify.main())
    text = verify.MANIFEST.read_text(encoding="utf-8")
    self.assertIn(verify.REQUIRED_SERVICE, text)
    for permission in verify.REQUIRED_PERMISSIONS:
      self.assertIn(permission, text)


if __name__ == "__main__":
  unittest.main()
