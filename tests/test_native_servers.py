"""Reversible native config operations on synthetic game bundles."""
import json
from pathlib import Path
import tempfile
import sys
import unittest

sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"desktop"))
import native_servers as n


class NativeServerTests(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root=Path(self.temp.name).resolve()
        self.bundle=self.root/"Example.app"
        self.config=self.bundle/"Contents/Resources/games/Jokeboat/jbg.config.jet"
        self.config.parent.mkdir(parents=True)
        self.initial=b'{"serverUrl":"ecast.jackboxgames.com","StoreFront":"Steam","env":"mac"}\n'
        self.config.write_bytes(self.initial)
        self.state=self.root/"state"

    def test_roundtrip(self):
        plan=n.operation(self.bundle,self.state,"klucva",preview=True)
        self.assertEqual(self.config.read_bytes(),self.initial)
        self.assertEqual(plan["files"],1)
        n.operation(self.bundle,self.state,"klucva",expected=plan["plan"])
        self.assertEqual(json.loads(self.config.read_bytes())["env"],"mac")
        self.assertEqual(n.status(self.bundle,self.state,"klucva")["configured"],1)
        next_plan=n.operation(self.bundle,self.state,"rujackbox",preview=True)
        n.operation(self.bundle,self.state,"rujackbox",expected=next_plan["plan"])
        restore=n.operation(self.bundle,self.state,"rujackbox",restore=True,preview=True)
        n.operation(self.bundle,self.state,"rujackbox",restore=True,expected=restore["plan"])
        self.assertEqual(self.config.read_bytes(),self.initial)

    def test_drift_rejected(self):
        plan=n.operation(self.bundle,self.state,"klucva",preview=True)
        n.operation(self.bundle,self.state,"klucva",expected=plan["plan"])
        self.config.write_bytes(self.initial)
        self.assertTrue(n.status(self.bundle,self.state,"klucva")["games"][0]["changed"])
        with self.assertRaises(ValueError):
            n.operation(self.bundle,self.state,"klucva",restore=True,preview=True)

    def test_preview_fingerprint(self):
        plan=n.operation(self.bundle,self.state,"klucva",preview=True)
        self.config.write_bytes(self.initial.replace(b'"mac"',b'"pc"'))
        with self.assertRaises(ValueError):
            n.operation(self.bundle,self.state,"klucva",expected=plan["plan"])

    def test_reject_duplicate_config_keys(self):
        self.config.write_bytes(b'{"serverUrl":"one","serverUrl":"two"}')
        with self.assertRaises(ValueError):
            n.operation(self.bundle,self.state,"klucva",preview=True)
