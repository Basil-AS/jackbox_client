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
                assert m.steam_status("klucva")["configured"]==0
                arg.dry_run=False
                m.apply("klucva",arg)
                assert get(config.read_text(),"434170") == '-foo "hello world" -jbg.config serverUrl=jb-ecast.klucva.ru'
                assert get(config.read_text(),"1005300") == '-jbg.config serverUrl=jb-ecast.klucva.ru'
                assert get(config.read_text(),"1552350") == '-jbg.config serverUrl=jb-ecast.klucva.ru'
                assert m.steam_status("klucva")["configured"]==3
                assert get(config.read_text(),"999") == '-other'
                arg.pack=[3]
                m.apply("auto",arg)
                assert "_wrap %command%" in get(config.read_text(),"434170")
                assert "serverUrl=jb-ecast" not in get(config.read_text(),"434170")
                assert m.steam_status("auto")["configured"]==1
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
                assert m.steam_status("klucva")["configured"]==2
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

    def test_ranked_servers_and_controllers(self):
        rows = {
            ("backend", "klucva", m.BACKENDS["klucva"], m.API_PATH, "api"): m.summarize([sample(404, 60, json=True)] * 3, "api"),
            ("backend", "rujackbox", m.BACKENDS["rujackbox"], m.API_PATH, "api"): m.summarize([sample(404, 120, json=True)] * 3, "api"),
            ("backend", "official", m.BACKENDS["official"], m.API_PATH, "api"): m.summarize([sample(0, ok=False)] * 3, "api"),
            ("controller", "WI", m.CONTROLLERS["WI"], "/", "http"): m.summarize([sample(200, 90)] * 3, "http"),
            ("controller", "RU", m.CONTROLLERS["RU"], "/", "http"): m.summarize([sample(200, 70)] * 3, "http"),
            ("controller", "Official", m.CONTROLLERS["Official"], "/", "http"): m.summarize([sample(0, ok=False)] * 3, "http"),
        }
        report = m.report_json(rows)
        self.assertEqual(report["best_server"]["id"], "klucva")
        self.assertEqual(report["best_server"]["label"], "Клюква")
        self.assertEqual(report["best_controller"]["id"], "WI")
        self.assertEqual(report["ranked_servers"][0]["rank"], 1)
        self.assertEqual(report["ranked_servers"][0]["id"], "klucva")
        self.assertEqual(report["ranked_servers"][-1]["id"], "official")
        self.assertEqual(report["ranked_controllers"][0]["id"], "RU")
        self.assertTrue(report["ranked_controllers"][0]["compatible"])
        self.assertEqual(report["ranked_controllers"][-1]["id"], "Official")

    def test_updater_integrity_and_cli_self_update(self):
        import hashlib
        import zipfile
        sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "desktop"))
        import updater

        self.assertEqual(updater.parse_semver("v0.6.0"), (0, 6, 0))
        self.assertEqual(updater.parse_semver("1.2.3"), (1, 2, 3))
        with self.assertRaises(ValueError):
            updater.parse_semver("bad-tag")
        self.assertEqual(
            updater.platform_asset_name("0.6.0", "launcher", system="Windows", machine="AMD64", frozen=True),
            "jackbox-launcher-0.6.0-windows-x64.zip",
        )
        self.assertEqual(
            updater.platform_asset_name("0.6.0", "cli", system="Linux", machine="x86_64", frozen=True),
            "jackbox-desktop-0.6.0-linux-x64.zip",
        )

        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            archive = tmp_path / "jackbox-desktop-0.7.0-linux-x64.zip"
            with zipfile.ZipFile(archive, "w") as zf:
                zf.writestr("jackboxctl", b"#!/bin/sh\necho 0.7.0\n")
            digest = hashlib.sha256(archive.read_bytes()).hexdigest()
            sums_text = f"{digest}  {archive.name}\n"
            sums_map = updater.parse_sha256sums(sums_text)
            self.assertEqual(
                updater.verify_file_integrity(archive, archive.name, sums_map, api_digest=f"sha256:{digest}"),
                digest,
            )
            with self.assertRaises(RuntimeError):
                updater.verify_file_integrity(archive, archive.name, {archive.name: "0" * 64})
            with self.assertRaises(RuntimeError):
                updater.verify_file_integrity(archive, archive.name, sums_map, api_digest="sha256:" + "f" * 64)

            base_dl = "https://github.com/Basil-AS/jackbox_client/releases/download/v0.7.0/"
            release_payload = {
                "tag_name": "v0.7.0",
                "draft": False,
                "prerelease": False,
                "html_url": "https://github.com/Basil-AS/jackbox_client/releases/tag/v0.7.0",
                "body": "Release notes",
                "assets": [
                    {"name": archive.name, "browser_download_url": base_dl + archive.name, "size": archive.stat().st_size, "digest": f"sha256:{digest}"},
                    {"name": "SHA256SUMS.txt", "browser_download_url": base_dl + "SHA256SUMS.txt", "size": len(sums_text)},
                    {"name": "SHA256SUMS.txt.sigstore.json", "browser_download_url": base_dl + "SHA256SUMS.txt.sigstore.json", "size": 2},
                ],
            }
            info = updater.check_update(
                "0.6.0", target="cli", fetch_json=lambda _u: release_payload,
                system="Linux", machine="x86_64", frozen=True,
            )
            self.assertTrue(info["update_available"])
            self.assertTrue(info["signed_bundle"])

            # Untrusted URL must be rejected.
            bad_payload = dict(release_payload, assets=[{"name": archive.name, "browser_download_url": "https://evil.invalid/x.zip"}])
            with self.assertRaises(RuntimeError):
                updater.check_update("0.6.0", target="cli", fetch_json=lambda _u: bad_payload, system="Linux", machine="x86_64", frozen=True)

            # End-to-end frozen CLI self-update with local files.
            fake_exe = tmp_path / "jackboxctl"
            fake_exe.write_bytes(b"old-binary")

            def fake_download(url, dest):
                if url.endswith("SHA256SUMS.txt"):
                    Path(dest).write_text(sums_text, encoding="utf-8")
                elif url.endswith(".sigstore.json"):
                    Path(dest).write_text("{}", encoding="utf-8")
                else:
                    Path(dest).write_bytes(archive.read_bytes())
                return Path(dest)

            with patch.object(updater.shutil, "which", return_value=None):
                res = updater.apply_update(
                    "0.6.0",
                    target="cli",
                    fetch_json=lambda _u: release_payload,
                    downloader=fake_download,
                    system="Linux",
                    machine="x86_64",
                    frozen=True,
                    exe_path=fake_exe,
                )
            self.assertTrue(res["updated"])
            self.assertEqual(res["version"], "0.7.0")
            self.assertEqual(fake_exe.read_bytes(), b"#!/bin/sh\necho 0.7.0\n")

def sample(code=200,t=10,ok=True,json=False):
    return {"ok":ok,"code":code,"ttfb":t,"dns":2,"tcp":3,"tls":4,"json":json,"type":"application/json" if json else "text/html","ip":"127.0.0.1"}
def row(name,path,data):
    return ("backend",name,m.BACKENDS[name],path,"api" if path != "/" else "http"), m.summarize(data,"api" if path!="/" else "http")
