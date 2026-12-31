import json
import re
import unittest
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
