"""Synthetic local fixtures only: no game assets or real player data."""
import json
from pathlib import Path
import stat
import sys
import tempfile
import unittest
from unittest.mock import patch
import zipfile

sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"desktop"))
import mod_manager as m


class ModManagerTests(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root=Path(self.temp.name).resolve()
        self.target=self.root/"pack"/"games"/"TriviaDeath2"
        self.original=self.target/"content"/"questions.json"
        self.original.parent.mkdir(parents=True)
        self.original.write_bytes(b"synthetic translated original")
        self.added=self.target/"content"/"extra.json"
        self.state=self.root/"state"
        self.source=self.root/"mod.zip"
        self.mod="tmp2-ce-pack6"
        self.bundle()

    def bundle(self, extra=None, replacement=b"synthetic replacement"):
        with zipfile.ZipFile(self.source,"w") as z:
            z.writestr("games/TriviaDeath2/content/questions.json",replacement)
            z.writestr("games/TriviaDeath2/content/extra.json",b"synthetic addition")
            if extra:
                for name,data in extra: z.writestr(name,data)

    def plan(self):
        return m.preview(self.mod,self.target,self.source,self.state)

    def install(self):
        return m.install(self.mod,self.target,self.source,self.state,self.plan()["plan"])

    def test_roundtrip(self):
        plan=self.plan()
        self.assertEqual((plan["replace"],plan["add"]),(1,1))
        self.assertEqual(self.original.read_bytes(),b"synthetic translated original")
        self.assertFalse(self.added.exists())
        self.install()
        self.assertEqual(m.status(self.mod,self.target,self.state)["status"],"installed")
        self.assertEqual(self.original.read_bytes(),b"synthetic replacement")
        self.assertEqual(self.added.read_bytes(),b"synthetic addition")
        with self.assertRaises(ValueError): self.plan()
        m.restore(self.mod,self.target,self.state)
        self.assertEqual(self.original.read_bytes(),b"synthetic translated original")
        self.assertFalse(self.added.exists())
        self.assertEqual(m.status(self.mod,self.target,self.state)["status"],"not_managed")

    def test_conflict_after_install(self):
        self.install()
        self.original.write_bytes(b"synthetic external update")
        self.assertEqual(m.status(self.mod,self.target,self.state)["status"],"changed")
        with self.assertRaises(ValueError): m.restore(self.mod,self.target,self.state)
        self.assertEqual(self.original.read_bytes(),b"synthetic external update")
        self.assertTrue(self.added.exists())

    def test_changed_source(self):
        plan=self.plan()["plan"]
        self.bundle(replacement=b"new source")
        with self.assertRaises(ValueError):
            m.install(self.mod,self.target,self.source,self.state,plan)
        self.assertFalse(self.added.exists())

    def test_reject_unsafe_paths(self):
        for name in ("../outside.json","C:/unsafe.json","games/Other/file.json",
                     "games/TriviaDeath2/content/QUESTIONS.json","games/TriviaDeath2/evil.exe",
                     "games/TriviaDeath2/CON.json","games/TriviaDeath2/content/a:stream.json"):
            with self.subTest(name=name):
                self.bundle([(name,b"unsafe")])
                with self.assertRaises(ValueError): self.plan()
        self.assertFalse(self.added.exists())

    def test_zip_symlink(self):
        link=zipfile.ZipInfo("games/TriviaDeath2/link.json")
        link.create_system=3
        link.external_attr=(stat.S_IFLNK|0o777)<<16
        self.bundle([(link,b"../outside")])
        with self.assertRaises(ValueError): self.plan()

    def test_directory_payload(self):
        folder=self.root/"payload"
        (folder/"content").mkdir(parents=True)
        (folder/"content/questions.json").write_bytes(b"folder mod")
        plan=m.preview(self.mod,self.target,folder,self.state)
        m.install(self.mod,self.target,folder,self.state,plan["plan"])
        self.assertEqual(self.original.read_bytes(),b"folder mod")
        m.restore(self.mod,self.target,self.state)

    def test_rollback_after_write_error(self):
        plan=self.plan()["plan"]
        copy=m.atomic_copy
        def fail_once(src,dst,mode=None):
            if dst==self.original and Path(src).name=="questions.json" and "jackbox-mod-" in str(src):
                raise OSError("synthetic write failure")
            return copy(src,dst,mode)
        with patch.object(m,"atomic_copy",side_effect=fail_once):
            with self.assertRaises(OSError):
                m.install(self.mod,self.target,self.source,self.state,plan)
        self.assertFalse(self.added.exists())
        self.assertEqual(self.original.read_bytes(),b"synthetic translated original")
        self.assertEqual(m.status(self.mod,self.target,self.state)["status"],"not_managed")

    def test_pending_recovery(self):
        self.install()
        directory=m.state_dir(self.state,self.target)
        obj=m.get_journal(self.state,self.target)
        obj["phase"]="pending"
        m.write_json(directory/"journal.json",obj)
        self.original.write_bytes(b"synthetic translated original")
        self.assertEqual(m.status(self.mod,self.target,self.state)["status"],"pending")
        m.restore(self.mod,self.target,self.state)
        self.assertFalse(self.added.exists())

    def test_inventory_and_missing_target(self):
        self.install()
        items=m.inventory(self.state)
        self.assertEqual(len(items),1)
        self.assertEqual(items[0]["mod"],self.mod)
        self.assertEqual(items[0]["phase"],"installed")
        self.assertEqual(Path(items[0]["target"]),self.target)
        renamed=self.target.with_name("MovedGame")
        self.target.rename(renamed)
        self.assertEqual(m.inventory(self.state)[0]["phase"],"missing")
        renamed.rename(self.target)
        m.restore(self.mod,self.target,self.state)
        self.assertEqual(m.inventory(self.state),[])

    def test_toggle_keeps_exact_original(self):
        self.install()
        m.toggle(self.mod,self.target,self.state,False)
        self.assertEqual(m.status(self.mod,self.target,self.state)["status"],"disabled")
        self.assertEqual(self.original.read_bytes(),b"synthetic translated original")
        self.assertFalse(self.added.exists())
        m.toggle(self.mod,self.target,self.state,True)
        self.assertEqual(self.original.read_bytes(),b"synthetic replacement")
        self.assertTrue(self.added.exists())
        m.toggle(self.mod,self.target,self.state,False)
        m.restore(self.mod,self.target,self.state)
        self.assertEqual(m.inventory(self.state),[])

    def test_mac_bundle_windows_mod_and_config_preserved(self):
        bundle=self.root/"Example.app"
        game=bundle/"Contents/Resources/games/Jokeboat"
        game.mkdir(parents=True)
        config=game/"jbg.config.jet"
        config.write_bytes(b'{"env":"mac","serverUrl":"example.invalid"}')
        (game/"content.jet").write_bytes(b"old")
        with zipfile.ZipFile(self.source,"w") as z:
            z.writestr("Cringboat.txt",b"instructions")
            z.writestr("games/Jokeboat/jbg.config.jet",b'{"env":"pc"}')
            z.writestr("games/Jokeboat/content.jet",b"new")
            z.writestr("games/Jokeboat/sound.bank",b"data")
            z.writestr("games/Jokeboat/movie.usm",b"data")
        plan=m.preview("cringe-boat",bundle,self.source,self.state)
        self.assertEqual(plan["files"],3)
        m.install("cringe-boat",bundle,self.source,self.state,plan["plan"])
        self.assertEqual(config.read_bytes(),b'{"env":"mac","serverUrl":"example.invalid"}')
        self.assertEqual((game/"content.jet").read_bytes(),b"new")
        m.restore("cringe-boat",bundle,self.state)
        self.assertEqual((game/"content.jet").read_bytes(),b"old")

    def test_catalog_only_rejected(self):
        with self.assertRaises(ValueError): m.entry("forsen")
