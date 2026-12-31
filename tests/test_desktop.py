import importlib.util
import unittest
import os
import sys
import tempfile
from pathlib import Path
from unittest.mock import patch
from argparse import Namespace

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

    def test_release_version_and_frozen_wrapper(self):
        self.assertRegex(m.VERSION, r"^[0-9]+\.[0-9]+\.[0-9]+$")
        with patch.object(sys, "frozen", True, create=True), patch.object(sys, "executable", "/example/jackboxctl"):
            self.assertEqual(m.desired_options("auto", "--test"), '"/example/jackboxctl" _wrap %command% --test')

    def test_machine_readable_diagnostics(self):
        import json
        rows=dict([row("klucva",m.API_PATH,[sample(404,60,json=True)]*2)])
        report=m.report_json(rows)
        self.assertEqual(report["backend"],"klucva")
        self.assertIn("WI",report["controllers"])
        json.dumps(report,allow_nan=False)
        empty=dict([row("klucva",m.API_PATH,[sample(0,ok=False)]*2)])
        self.assertIsNone(m.report_json(empty)["rows"][0]["median"])

    def test_room_one_selected_origin(self):
        with patch.object(m,"request",return_value={"ok":True,"code":200,"body":{"code":"ABCD"},"cors":"https://jackbox.fun"}) as request:
            m.room_test("ABCD","klucva",2,"WI")
            request.assert_called_once_with(m.BACKENDS["klucva"],"/api/v2/rooms/ABCD",2,origin="https://jackbox.fun")
        with patch.object(m,"request") as request:
            with self.assertRaises(ValueError): m.room_test("ABCD","klucva",2,"Unverified 1")
            request.assert_not_called()

    def test_platform_override(self):
        with patch.dict(os.environ, {"JACKBOX_STEAM_DIR": "example-steam"}):
            self.assertEqual(m.steam_dir(), Path("example-steam"))

def sample(code=200,t=10,ok=True,json=False):
    return {"ok":ok,"code":code,"ttfb":t,"dns":2,"tcp":3,"tls":4,"json":json,"type":"application/json" if json else "text/html","ip":"127.0.0.1"}
def row(name,path,data):
    return ("backend",name,m.BACKENDS[name],path,"api" if path != "/" else "http"), m.summarize(data,"api" if path!="/" else "http")
