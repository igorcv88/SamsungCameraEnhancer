import unittest
from version import resolve

SHA = "a" * 64


class VersionTests(unittest.TestCase):
    def test_initial(self):
        self.assertEqual(resolve([], []), dict(version_name="0.5.0", version_code=1000, tag_name="v0.5.0"))

    def test_next_and_numeric_order(self):
        self.assertEqual(resolve(["v0.5.9", "v0.5.10", "other"], [])["version_name"], "0.5.11")

    def test_preview_upgrades_release_and_next_release_upgrades_preview(self):
        tags = ["v0.5.0"]
        preview = resolve(tags, [], True, 2, SHA)
        self.assertEqual(preview["version_name"], "0.5.1+pr2.aaaaaaaaaaaa")
        self.assertEqual(preview["tag_name"], "")
        self.assertLess(resolve([], [])["version_code"], preview["version_code"])
        self.assertLess(preview["version_code"], resolve(tags, [])["version_code"])

    def test_first_preview(self):
        self.assertEqual(resolve([], [], True, 2, SHA)["version_code"], 999)

    def test_rerun_reuses_tag(self):
        self.assertEqual(resolve(["v0.5.0", "v0.5.1"], ["v0.5.0"])["tag_name"], "v0.5.0")

    def test_reject_invalid_preview(self):
        with self.assertRaises(ValueError):
            resolve([], [], True, 0, SHA)


if __name__ == "__main__":
    unittest.main()
