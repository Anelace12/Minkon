"""Exercise the public-link checks independently of the current development version."""
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import check_release


class ReleaseCopyTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.dir.cleanup)
        self.root = Path(self.dir.name)
        root = patch.object(check_release, "ROOT", self.root)
        root.start()
        self.addCleanup(root.stop)
        self.versions = ("0.7.0-dev", "0.5.2")
        self.settings = "Minkon-Settings-1.2.apk"
        self.public = "Minkon 0.5.2 English Anelace12/Minkon/releases/tag/v0.5.2\n" + "\n".join(
            f"Anelace12/Minkon/releases/download/v0.5.2/{name}"
            for name in ("Minkon-0.5.2.apk", self.settings, "SHA256SUMS.txt")
        )
        for file in ("README.md", "README.en.md", "release-notes/v0.5.2.md"):
            self.write(file, self.public)
        self.write("release-notes/v0.7.0-dev.md", "Minkon 0.7.0-dev 未发布 English Unreleased")
        self.changelogs(self.versions)

    def write(self, name, text):
        target = self.root / name
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text, encoding="utf-8")

    def changelogs(self, versions, folders=("raw", "raw-en", "raw-zh-rTW")):
        changelog = "".join(f'<changelogversion versionName="{version}"><changelogtext>Details</changelogtext>'
                            '</changelogversion>' for version in versions)
        for folder in folders:
            self.write(f"app/src/main/res/{folder}/changelog_release.xml", f"<changelog>{changelog}</changelog>")

    def test_dev_and_stable_require_the_correct_published_binaries(self):
        self.assertEqual(check_release.check_copy(self.versions[0], self.settings), "0.5.2")
        self.changelogs(self.versions[1:])
        self.assertEqual(check_release.check_copy("0.5.2", self.settings), "0.5.2")
        self.write("README.en.md", self.public.replace("Minkon-0.5.2.apk", "Minkon-0.5.1.apk"))
        with self.assertRaises(SystemExit):
            check_release.check_copy("0.5.2", self.settings)

    def test_dev_rejects_an_unpublished_link_or_a_missing_stable_checksum(self):
        for broken in (self.public + " releases/download/v0.7.0-dev/debug.apk",
                       self.public.replace("SHA256SUMS.txt", "")):
            self.write("README.md", broken)
            with self.assertRaises(SystemExit):
                check_release.check_copy(self.versions[0], self.settings)

    def test_all_languages_require_the_same_public_baseline(self):
        self.changelogs((self.versions[0], "0.5.1"), ("raw-en",))
        with self.assertRaises(SystemExit):
            check_release.check_copy(self.versions[0], self.settings)


if __name__ == "__main__":
    unittest.main()
