import json
import re
import unittest
import zipfile
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
class LauncherTests(unittest.TestCase):
    def test_all_catalog_variants_have_localized_text(self):
        rows=[line.split("\t") for line in (ROOT/"launcher/catalog_ru.tsv").read_text(encoding="utf-8").splitlines()]
        self.assertTrue(all(len(row)==3 for row in rows))
        titles={row[0]:row[1:] for row in rows}
        self.assertEqual(len(titles),len(rows))
        ids=json.loads((ROOT/"launcher/catalog_ids.json").read_text(encoding="utf-8"))
        self.assertGreaterEqual(len(ids),129)
        for game_id in ids:
            key=re.sub(r"(_ms|_starter|_standalone)+$","",game_id)
            title,desc=titles[key]
            self.assertRegex(title,r"[А-Яа-яЁё]")
            self.assertRegex(desc,r"[А-Яа-яЁё]")
        expected_whatif={
            "quiplash2":"Смехлыст 2",
            "fibbage3":"Бредовуха 3",
            "drawful_animate":"Рисовач: Анимач",
            "teeko":"Футбол К.О.",
            "thepollmine":"Подземнения",
            "doominate":"Громинант",
        }
        for key,expected_title in expected_whatif.items():
            self.assertEqual(titles[key][0],expected_title)
    def test_brand_archive_contains_expected_resources(self):
        names={"assets/logo.png","windows/runner/resources/app_icon.ico"}
        names.update(f"macos/Runner/Assets.xcassets/AppIcon.appiconset/app_icon_{n}.png" for n in (16,32,64,128,256,512,1024))
        with zipfile.ZipFile(ROOT/"launcher/branding.zip") as archive:
            self.assertEqual(set(archive.namelist()),names)
            self.assertIsNone(archive.testzip())
            self.assertTrue(archive.read("assets/logo.png").startswith(b"\x89PNG\r\n\x1a\n"))
            self.assertTrue(archive.read("windows/runner/resources/app_icon.ico").startswith(b"\x00\x00\x01\x00"))
