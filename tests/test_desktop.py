import importlib.util
import os
import sys
import tempfile
import unittest
from argparse import Namespace
from pathlib import Path
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("jbc", Path(__file__).resolve().parents[1] / "desktop/jackboxctl.py")
m = importlib.util.module_from_spec(spec)
sys.modules[spec.name] = m
spec.loader.exec_module(m)

VDF = r'''"UserLocalConfigStore"
{
  "Software" {
   "Valve" {
    "Steam" {
     "apps" {
      "434170" {
        "LastPlayed" "123"
        "LaunchOptions" "-foo \"hello world\""
      }
      "999" { "LaunchOptions" "-other" }
     }
     "Other" "keep me"
    }
   }
  }
  // preserved
}'''
def get(text, app):
    p=m.get_node(m.parse(text),m.APPS_PATH+(app,))
    return m.value(p,"LaunchOptions") if p else None
class DesktopTests(unittest.TestCase):
    def test_vdf(self):
        assert get(VDF,"434170") == '-foo "hello world"'
        v = m.edit(VDF,m.APPS_PATH+("434170","LaunchOptions"),'a "b" \\c')
        assert get(v,"434170") == 'a "b" \\c'
        assert get(v,"999") == "-other"
        v = m.edit(v,m.APPS_PATH+("1005300","LaunchOptions"),"-test")
        assert get(v,"1005300") == "-test"
        v = m.edit(v,m.APPS_PATH+("1005300","LaunchOptions"),None)
        assert get(v,"1005300") is None
        assert "// preserved" in v
        assert m.base_options('-foo "hello world" -jbg.config serverUrl="old"') == '-foo "hello world"'
        assert m.desired_options("klucva",'--test') == '--test -jbg.config serverUrl=jb-ecast.klucva.ru'
        try: m.base_options("wrapper %command%")
        except ValueError: pass
        else: raise AssertionError("wrapper guard")
        print("PASS lossless VDF editing, strings, removal, guard")

    def test_batch_restore(self):
        with tempfile.TemporaryDirectory() as tmp:
            m.STEAM=Path(tmp)/"Steam"
            m.STATE=Path(tmp)/"State"
            root=m.STEAM/"steamapps"; root.mkdir(parents=True)
            for n,appid in [(3,"434170"),(6,"1005300"),(8,"1552350")]:
                (root/f"appmanifest_{appid}.acf").write_text(f'"AppState" {{ "appid" "{appid}" "name" "The Jackbox Party Pack {n}" }}')
            (root/"appmanifest_999.acf").write_text('"AppState" { "appid" "999" "name" "Other Game" }')
            config=m.STEAM/"userdata/123/config/localconfig.vdf"
            config.parent.mkdir(parents=True)
            config.write_text(VDF)
            arg=Namespace(pack=None,account=None,dry_run=True)
            with patch.object(m,"steam_closed"):
                m.apply("klucva",arg)
                assert config.read_text()==VDF
                arg.dry_run=False
                m.apply("klucva",arg)
                assert get(config.read_text(),"434170") == '-foo "hello world" -jbg.config serverUrl=jb-ecast.klucva.ru'
                assert get(config.read_text(),"1005300") == '-jbg.config serverUrl=jb-ecast.klucva.ru'
                assert get(config.read_text(),"1552350") == '-jbg.config serverUrl=jb-ecast.klucva.ru'
                assert get(config.read_text(),"999") == '-other'
                arg.pack=[3]
                m.apply("auto",arg)
                assert "_wrap %command%" in get(config.read_text(),"434170")
                assert "serverUrl=jb-ecast" not in get(config.read_text(),"434170")
                assert get(config.read_text(),"1005300") == '-jbg.config serverUrl=jb-ecast.klucva.ru'
                arg.pack=None
                m.apply(None,arg,restore=True)
                assert get(config.read_text(),"434170") == '-foo "hello world"'
                assert get(config.read_text(),"1005300") is None
                assert get(config.read_text(),"1552350") is None
                assert get(config.read_text(),"999") == '-other'
                assert "// preserved" in config.read_text()
                assert '"Other" "keep me"' in config.read_text()
                m.apply("klucva",arg)
                text=m.edit(config.read_text(),m.APPS_PATH+("434170","LaunchOptions"),"external-change")
                config.write_text(text)
                try: m.apply("rujackbox",arg)
                except ValueError: pass
                else: raise AssertionError("override conflict")
                assert config.read_text()==text
            print("PASS dry run, batch set, one-pack wrapper, restore, conflict protection")

    def test_ranking(self):
        rows=dict([row("klucva",m.API_PATH,[sample(404,60,json=True)]*2),row("rujackbox",m.API_PATH,[sample(404,80,json=True)]*2)])
        assert m.select_backend(rows)[0]=="klucva"
        rows=dict([row("klucva",m.API_PATH,[sample(0,ok=False)]*2),row("rujackbox",m.API_PATH,[sample(404,80,json=True)]*2)])
        assert m.select_backend(rows)[0]=="rujackbox"
        rows=dict([row("klucva",m.API_PATH,[sample(0,ok=False)]*2),row("rujackbox",m.API_PATH,[sample(0,ok=False)]*2),row("klucva-port",m.API_PATH,[sample(404,80,json=True)]*2)])
        assert m.select_backend(rows)[0]=="klucva-port"
        rows=dict([row("klucva","/",[sample(200,40)]*2)])
        assert m.select_backend(rows)[0]=="klucva"
        assert "только HTTPS" in m.select_backend(rows)[1]
        print("PASS backend ranking/failover and root-only warning")
        assert m.select_backend(rows, require_api=True)[0] is None

    def test_platform_override(self):
        with patch.dict(os.environ, {"JACKBOX_STEAM_DIR": "example-steam"}):
            self.assertEqual(m.steam_dir(), Path("example-steam"))

    def test_linux_paths_and_dedup(self):
        with tempfile.TemporaryDirectory() as tmp:
            home = Path(tmp)
            native = home / ".local/share/Steam"
            (native / "userdata/123/config").mkdir(parents=True)
            (native / "userdata/123/config/localconfig.vdf").write_text(VDF, encoding="utf-8")
            self.assertEqual(m.steam_dir("Linux", home, {}), native)
            self.assertEqual(m.state_dir("Linux", home, {}), home / ".local/state/jackboxctl")
            self.assertEqual(
                m.state_dir("Linux", home, {"XDG_STATE_HOME": str(home / "custom-state")}),
                home / "custom-state/jackboxctl",
            )
            if os.name != "nt":
                (home / ".steam").mkdir(exist_ok=True)
                (home / ".steam/steam").symlink_to(native)
                self.assertEqual(len(m.active_linux_steam_dirs(home, {})), 1)
            flatpak = home / ".var/app/com.valvesoftware.Steam/.local/share/Steam"
            (flatpak / "userdata/456/config").mkdir(parents=True)
            (flatpak / "userdata/456/config/localconfig.vdf").write_text(VDF, encoding="utf-8")
            self.assertEqual(len(m.active_linux_steam_dirs(home, {})), 2)
            with (
                patch.object(m, "LINUX", True),
                patch.object(m, "STEAM", native),
                patch.object(m, "steam_dir", return_value=native),
                patch.object(m, "active_linux_steam_dirs", return_value=[native, flatpak]),
                patch.dict(os.environ, {}, clear=False),
            ):
                os.environ.pop("JACKBOX_STEAM_DIR", None)
                with self.assertRaises(ValueError):
                    m.apply("klucva", Namespace(pack=None, account=None, dry_run=True))
        with tempfile.TemporaryDirectory() as tmp:
            home = Path(tmp)
            snap = home / "snap/steam/common/.local/share/Steam"
            (snap / "steamapps").mkdir(parents=True)
            self.assertEqual(m.steam_dir("Linux", home, {}), snap)

    def test_official_and_compatible_pairs(self):
        ctrl_rows = dict([
            ctrl_row("WI", [sample(200, 120)] * 2),
            ctrl_row("RU", [sample(200, 40)] * 2),
            ctrl_row("The Box", [sample(200, 20)] * 2),
            ctrl_row("Official", [sample(200, 50)] * 2),
            row("official", m.API_PATH, [sample(404, 55, json=True)] * 2),
            row("klucva", m.API_PATH, [sample(404, 60, json=True)] * 2),
        ])
        self.assertEqual(m.select_controller(ctrl_rows, "klucva"), "WI")
        self.assertEqual(m.select_controller(ctrl_rows, "rujackbox"), "WI")
        self.assertIsNone(m.select_controller(ctrl_rows, "klucva-port"))
        ok, msg = m.official_pair_status(ctrl_rows)
        self.assertTrue(ok)
        self.assertIn("ecast.jackboxgames.com", msg)
        only_thebox = dict([ctrl_row("The Box", [sample(200, 20)] * 2)])
        self.assertIsNone(m.select_controller(only_thebox, "rujackbox"))
        https_only = dict([
            ctrl_row("Official", [sample(200, 50)] * 2),
            row("official", "/", [sample(200, 50)] * 2),
        ])
        ok2, msg2 = m.official_pair_status(https_only)
        self.assertFalse(ok2)
        self.assertIn("HTTPS", msg2)
        opt = m.desired_options("auto-official", "-foo")
        self.assertIn("_wrap --prefer-official %command%", opt)
        with tempfile.TemporaryDirectory() as tmp:
            m.STATE = Path(tmp) / "State"
            exec_calls = []
            def fake_exec(prog, argv):
                exec_calls.append((prog, list(argv)))
            with (
                patch.object(m, "WINDOWS", False),
                patch.object(m, "os") as fake_os,
                patch.object(m, "scan", return_value=ctrl_rows),
            ):
                fake_os.execvp.side_effect = fake_exec
                m.wrap(["--prefer-official", "/bin/game", "--arg"])
                self.assertEqual(exec_calls[-1][1], ["/bin/game", "--arg"])
            fallback_rows = dict([
                row("official", m.API_PATH, [sample(0, ok=False)] * 2),
                row("klucva", m.API_PATH, [sample(404, 60, json=True)] * 2),
            ])
            with (
                patch.object(m, "WINDOWS", False),
                patch.object(m, "os") as fake_os,
                patch.object(m, "scan", return_value=fallback_rows),
            ):
                fake_os.execvp.side_effect = fake_exec
                m.wrap(["--prefer-official", "/bin/game"])
                self.assertEqual(
                    exec_calls[-1][1],
                    ["/bin/game", "-jbg.config", "serverUrl=jb-ecast.klucva.ru"],
                )

    def test_version_synced(self):
        self.assertEqual(m.DEFAULT_VERSION, m.resolve_version())


def sample(code=200, t=10, ok=True, json=False):
    return {
        "ok": ok, "code": code, "ttfb": t, "dns": 2, "tcp": 3, "tls": 4,
        "json": json, "type": "application/json" if json else "text/html", "ip": "127.0.0.1",
    }


def row(name, path, data):
    return (
        ("backend", name, m.BACKENDS[name], path, "api" if path != "/" else "http"),
        m.summarize(data, "api" if path != "/" else "http"),
    )


def ctrl_row(name, data):
    return (
        ("controller", name, m.CONTROLLERS[name], "/", "http"),
        m.summarize(data, "http"),
    )
