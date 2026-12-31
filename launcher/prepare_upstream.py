"""Apply the maintained GPL-3.0 launcher overlay to a pinned upstream checkout."""
from pathlib import Path
import json
import re
import shutil
import sys
import zipfile

here = Path(__file__).resolve().parent
upstream = Path(sys.argv[1]).resolve() / "jackbox_patcher"
lib = upstream/"lib"

def replace(file, needle, replacement):
    p=lib/file
    s=p.read_text(encoding="utf-8")
    if s.count(needle) != 1:
        raise RuntimeError(f"Upstream patch context mismatch: {file}: {needle[:60]}")
    p.write_text(s.replace(needle,replacement),encoding="utf-8")

def prepend(file, line):
    p=lib/file
    p.write_text(line+"\n"+p.read_text(encoding="utf-8"),encoding="utf-8")

def literal(value):
    # Dart supports these JSON-escaped strings. Escape dollar interpolation.
    return json.dumps(value,ensure_ascii=False).replace("$",r"\$")

local = {}
for row in (here/"catalog_ru.tsv").read_text(encoding="utf-8").splitlines():
    game_id,title,desc=row.split("\t")
    if game_id in local: raise RuntimeError(f"Duplicate game ID: {game_id}")
    local[game_id]=(title,desc)
ids=json.loads((here/"catalog_ids.json").read_text(encoding="utf-8"))
assert all(re.sub(r"(_ms|_starter|_standalone)+$","",key) in local for key in ids)
overlay=lib/"jackbox_client"
overlay.mkdir(exist_ok=True)
shutil.copy2(here/"server_tools.dart",overlay)
shutil.copy2(here/"mod_tools.dart",overlay)
lines=["// SPDX-License-Identifier: GPL-3.0-only",
       "class RussianCatalog {",
       "static const entries = <String,List<String>>{"]
for k,(title,desc) in local.items():
    lines.append(f"{literal(k)}: [{literal(title)}, {literal(desc)}],")
lines += ["};",
          "static List<String>? get(String id) => entries[id.replaceAll(RegExp(r'(_ms|_starter|_standalone)+$'), '')];",
          "static String title(String id,String fallback) => get(id)?[0] ?? fallback;",
          "static String description(String id,String fallback) => get(id)?[1] ?? fallback;",
          "}"]
(overlay/"russian_catalog.dart").write_text("\n".join(lines)+"\n",encoding="utf-8")
prepend("pages/main_container.dart","import 'package:jackbox_patcher/jackbox_client/server_tools.dart';")
prepend("pages/main_container.dart","import 'package:jackbox_patcher/jackbox_client/mod_tools.dart';")
replace("pages/main_container.dart",'TranslationsHelper().changeLocale(Locale("en"));','TranslationsHelper().changeLocale(const Locale("ru"));')
replace("pages/main_container.dart","locale: const Locale('en'),","locale: const Locale('ru'),")
replace("pages/main_container.dart",'        if (FlavorConfig.instance.name == "BETA")','''        if (!_loaded && !DeviceService.isWeb())
          Positioned(top: 18, right: 18, child: FilledButton(
            onPressed: () => showDialog(context: context, builder: (_) => const ServerTools()),
            child: const Text('Серверы и контроллеры'),
          )),
        if (!_loaded && !DeviceService.isWeb())
          Positioned(top: 18, left: 18, child: FilledButton(
            onPressed: () => showDialog(context: context, dismissWithEsc: false, builder: (_) => const ModTools()),
            child: const Text('Модификации'),
          )),
        if (FlavorConfig.instance.name == "BETA")''')
needle="              const SizedBox(height: 30),\n              !DeviceService.isWeb()"
replace("pages/main_container.dart",needle,'''              const SizedBox(height: 10),
              if (!DeviceService.isWeb())
                FilledButton(
                  onPressed: () => showDialog(context: context, builder: (_) => const ServerTools()),
                  child: const SizedBox(width: 300, child: Center(child: Text('Серверы и контроллеры'))),
                ),
              const SizedBox(height: 10),
              if (!DeviceService.isWeb())
                FilledButton(
                  onPressed: () => showDialog(context: context, dismissWithEsc: false, builder: (_) => const ModTools()),
                  child: const SizedBox(width: 300, child: Center(child: Text('Модификации'))),
                ),
              const SizedBox(height: 30),
              !DeviceService.isWeb()''')
prepend("model/jackbox/jackbox_game.dart","import 'package:jackbox_patcher/jackbox_client/russian_catalog.dart';")
replace("model/jackbox/jackbox_game.dart","  final String name;","  final String name;\n  final String? originalName;")
replace("model/jackbox/jackbox_game.dart","    required this.name,","    required this.name,\n    this.originalName,")
replace("model/jackbox/jackbox_game.dart","      name: json['name'],","      name: RussianCatalog.title(json['id'], json['name']),\n      originalName: json['original_name'] ?? json['name'],")
replace("model/jackbox/jackbox_game.dart",'return this.name.replaceAll(RegExp("[^a-zA-Z0-9 ]"), "");',
        'return (name + " " + (originalName ?? "")).replaceAll(RegExp(r"[^a-zA-Zа-яА-ЯёЁ0-9 ]"), "");')
replace("model/jackbox/jackbox_game.dart",'      "name": name,','      "name": name,\n      "original_name": originalName,')
prepend("model/jackbox/game_info/jackbox_game_info.dart","import 'package:jackbox_patcher/jackbox_client/russian_catalog.dart';")
for field,key in [("tagline","tagline"),("description","description"),("smallDescription","small_description")]:
    replace("model/jackbox/game_info/jackbox_game_info.dart",f"{field}: json['{key}'],",f"{field}: RussianCatalog.description(gameId, json['{key}']),")
prepend("services/launcher/launchers/steam_pack_launcher.dart","import 'package:jackbox_patcher/jackbox_client/server_tools.dart';")
replace("services/launcher/launchers/steam_pack_launcher.dart",'    await launchUrl(Uri.parse(','''    final host = await ServerBridge.launchHost;
    if (host != null) {
      parameters = parameters.isEmpty ? "/-jbg.config serverUrl=$host" : "$parameters -jbg.config serverUrl=$host";
    }
    await launchUrl(Uri.parse(''')
prepend("services/launcher/launchers/native_pack_launcher.dart","import 'package:jackbox_patcher/jackbox_client/server_tools.dart';")
replace("services/launcher/launchers/native_pack_launcher.dart",'''    String parameters = "";
    if (game != null && game.internalName != null && !useLoader(game)) {
      parameters =
          " -launchTo games%2F${game.internalName}%2F${game.internalName}.swf -jbg.config isBundle=false";
    }
    await Process.run("${userPack.path!}/${userPack.pack.executable}$parameters", [],
        workingDirectory: userPack.path);''','''    final args = <String>[];
    if (game != null && game.internalName != null && !useLoader(game)) {
      args.addAll(["-launchTo","games/${game.internalName}/${game.internalName}.swf","-jbg.config","isBundle=false"]);
    }
    final host = await ServerBridge.launchHost;
    if (host != null) args.addAll(["-jbg.config", "serverUrl=$host"]);
    final directory = userPack.path!;
    final executable = "$directory/${userPack.pack.executable}";
    if (Platform.isMacOS) {
      String? bundle;
      if (directory.toLowerCase().endsWith('.app') && await Directory(directory).exists()) {
        bundle = directory;
      } else if (executable.toLowerCase().endsWith('.app') && await Directory(executable).exists()) {
        bundle = executable;
      } else {
        final apps = await Directory(directory).list(followLinks:false)
          .where((entry) => entry is Directory && entry.path.toLowerCase().endsWith('.app')).toList();
        if (apps.length == 1) bundle = apps.single.path;
      }
      if (bundle != null) {
        final result = await Process.run('/usr/bin/open', ['-a', bundle, '--args', ...args]);
        if (result.exitCode != 0) throw StateError('Не удалось запустить приложение игры');
        return;
      }
    }
    await Process.start(executable,args,workingDirectory:directory,mode:ProcessStartMode.detached);''')
# Run the derivative without upstream error telemetry or embedded audio playback.
replace("main_release.dart","import 'package:sentry_flutter/sentry_flutter.dart';","")
p=lib/"main_release.dart"; s=p.read_text(encoding="utf-8"); start=s.index("  await SentryFlutter.init(")
p.write_text(s[:start]+"  runApp(MyApp());\n}\n",encoding="utf-8")
p=lib/"main_beta.dart"
s=p.read_text(encoding="utf-8").replace("import 'package:sentry_flutter/sentry_flutter.dart';","")
start=s.index("  if (kDebugMode) {")
p.write_text(s[:start]+"  runApp(FlavorBanner(color: Colors.orange, child: const MyApp()));\n}\n",encoding="utf-8")
p=lib/"services/statistics/statistics_sender.dart"
p.write_text("class StatisticsSender { static Future<void> sendOpenApp() async {} }\n",encoding="utf-8")
p=lib/"services/audio/sfx_service.dart";s=p.read_text(encoding="utf-8")
start=s.index("  Future<void> playSFX(")
s=s[:start]+"  Future<void> playSFX(SFX sfx) async {}\n}\n"
s=s.replace("import 'package:audioplayers/audioplayers.dart';","")
s=s.replace("  late AudioPlayer player = AudioPlayer();","")
s=s.replace("    player.onPlayerComplete.listen((event) {\n      isCurrentlyPlaying = false;\n    });","")
p.write_text(s,encoding="utf-8")
p=upstream/"pubspec.yaml";s=p.read_text(encoding="utf-8")
version=dict(line.split("=",1) for line in (here.parent/"version.properties").read_text().splitlines() if "=" in line)
s=re.sub(r"(?m)^version: .+$", "version: "+version["versionName"]+"+"+version["versionCode"], s)
s=s.replace("    - assets/audios/sfx/default/\n","")
s=re.sub(r"(?m)^  (sentry_flutter|audioplayers): .+\n","",s)
p.write_text(s,encoding="utf-8")
# The upstream macOS lock describes older plugin versions; regenerate from pinned Dart dependencies.
(upstream/"macos/Podfile.lock").unlink(missing_ok=True)
p=upstream/"macos/Podfile"
s=p.read_text(encoding="utf-8").replace("platform :osx, '10.14'","platform :osx, '11.0'")
p.write_text(s,encoding="utf-8")
p=upstream/"macos/Runner.xcodeproj/project.pbxproj"
s=p.read_text(encoding="utf-8")
s=re.sub(r"MACOSX_DEPLOYMENT_TARGET = 10\.(?:13|14|15);","MACOSX_DEPLOYMENT_TARGET = 11.0;",s)
p.write_text(s,encoding="utf-8")
# Shared original controller mark, rasterized from the Android vector in the main project.
with zipfile.ZipFile(here/"branding.zip") as archive:
    for name in archive.namelist():
        target = upstream/name
        if not target.is_file():
            raise RuntimeError(f"Missing original branding target: {name}")
        target.write_bytes(archive.read(name))
p=upstream/"macos/Runner/Configs/AppInfo.xcconfig"
s=p.read_text(encoding="utf-8")
s=s.replace("PRODUCT_BUNDLE_IDENTIFIER = com.example.jackboxPatcher","PRODUCT_BUNDLE_IDENTIFIER = org.jackboxcheck.launcher")
p.write_text(s,encoding="utf-8")
print(f"Applied launcher overlay; {len(local)} distinct localized IDs; {len(ids)} variants covered")
