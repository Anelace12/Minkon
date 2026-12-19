import tempfile
import unittest
from pathlib import Path

from merge_reader_profiles import profiles, read, render


class ProfileMergeTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)

    def trace(self, name, *rules):
        path = self.root / name
        path.write_text("\n".join(rules), encoding="utf-8")
        return path

    def test_launch_paths_share_dependencies_and_navigation_stays_in_baseline(self):
        new = self.trace("setup", "Lapp/mihonsy/Onboarding;", "SLlib/Shared;->start()V", "Llib/Once;")
        existing = self.trace("home", "Lapp/mihonsy/Home;", "HPLlib/Shared;->start()V")
        browse = self.trace("browse", "Lapp/mihonsy/Books;", "Llib/Once;")
        startup, baseline = profiles([new, existing], [browse])
        self.assertEqual(
            ["Lapp/mihonsy/Home;", "Lapp/mihonsy/Onboarding;", "HSPLlib/Shared;->start()V"],
            list(render(startup)),
        )
        self.assertEqual(set(startup) | {"Lapp/mihonsy/Books;", "Llib/Once;"}, set(baseline))
        self.assertEqual((startup, baseline), profiles([existing, new], [browse]))

    def test_excludes_dex_generated_names_without_dropping_kotlin_serializers(self):
        path = self.trace(
            "input", "Llib/Class$$ExternalSyntheticLambda1;", "SPLlib/Foo;->$r8$lambda$xyz()V",
            "Llib/Foo$$Lambda$0;", "Llib/Foo$$serializer;", "Llib/R$id;",
        )
        self.assertEqual(["Llib/Foo$$serializer;"], list(render(read([path]))))

    def test_rejects_logs_and_partial_descriptors(self):
        for line in ("Status: OK", "HSLlib/Type;", "Llib/A;->foo()V", "SLtype;->init("):
            with self.subTest(line=line), self.assertRaises(ValueError):
                read([self.trace("input", line)])


if __name__ == "__main__":
    unittest.main()
