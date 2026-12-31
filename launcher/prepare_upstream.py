"""Apply the maintained GPL-3.0 launcher overlay to a pinned upstream checkout."""
import json
import re
import shutil
import sys
import zipfile
from pathlib import Path

here = Path(__file__).resolve().parent
upstream = Path(sys.argv[1]).resolve() / "jackbox_patcher"
lib = upstream / "lib"

WHATIF_RU_IMAGES_BASE = (
    "https://raw.githubusercontent.com/wheatleyinspace/"
    "JackboxUtility-Server-ru-images/c3dc568491bd1cbffa32b281ec8b77dec58bedfe/assets"
)
WHATIF_RUSSIAN_CARDS = (
    "game_backgrounds/Bidiots.webp",
    "game_backgrounds/BombCorp.webp",
    "game_backgrounds/Bracketeering.webp",
    "game_backgrounds/Champdup.webp",
    "game_backgrounds/CivicDoodle.webp",
    "game_backgrounds/Dictionarium.webp",
    "game_backgrounds/DodoReMi.webp",
    "game_backgrounds/Drawful.webp",
    "game_backgrounds/Drawful2.webp",
    "game_backgrounds/DrawfulAnimate.webp",
    "game_backgrounds/Earwax.webp",
    "game_backgrounds/FakinIt.webp",
    "game_backgrounds/Fibbage3.webp",
    "game_backgrounds/Fibbage4.webp",
    "game_backgrounds/FibbageXL.webp",
    "game_backgrounds/FibbageXLStandalone.webp",
    "game_backgrounds/FixyText.webp",
    "game_backgrounds/Guesspionage.webp",
    "game_backgrounds/Hypnotorious.webp",
    "game_backgrounds/JobJob.webp",
    "game_backgrounds/JokeBoat.webp",
    "game_backgrounds/Junktopia.webp",
    "game_backgrounds/LieSwatter.webp",
    "game_backgrounds/MadVerseCity.webp",
    "game_backgrounds/MonsterSeekingMonster.webp",
    "game_backgrounds/Nonsensory.webp",
    "game_backgrounds/PatentlyStupid.webp",
    "game_backgrounds/PushTheButton.webp",
    "game_backgrounds/Quiplash.webp",
    "game_backgrounds/Quiplash2.webp",
    "game_backgrounds/Quiplash3.webp",
    "game_backgrounds/Quiplash3Starter.webp",
    "game_backgrounds/QuiplashXL.webp",
    "game_backgrounds/Quixort.webp",
    "game_backgrounds/RoleModels.webp",
    "game_backgrounds/Roomerang.webp",
    "game_backgrounds/SplitTheRoom.webp",
    "game_backgrounds/SurviveTheInternet.webp",
    "game_backgrounds/TalkingPoints.webp",
    "game_backgrounds/TeeKO.webp",
    "game_backgrounds/TeeKO2.webp",
    "game_backgrounds/TeeKOStarter.webp",
    "game_backgrounds/TheDevilsAndTheDetails.webp",
    "game_backgrounds/ThePollMine.webp",
    "game_backgrounds/TheWheelOfEnormousProportions.webp",
    "game_backgrounds/Timejinx.webp",
    "game_backgrounds/TriviaMurderParty.webp",
    "game_backgrounds/TriviaMurderParty2.webp",
    "game_backgrounds/TriviaMurderParty2Starter.webp",
    "game_backgrounds/WeaponsDrawn.webp",
    "game_backgrounds/WordSpud.webp",
    "game_backgrounds/YDKJFullStream.webp",
    "game_backgrounds/YDKJFullStreamc.webp",
    "game_backgrounds/ZeepleDome.webp",
)


def replace(file, needle, replacement):
    p = lib / file
    s = p.read_text(encoding="utf-8")
    if s.count(needle) != 1:
        raise RuntimeError(f"Upstream patch context mismatch: {file}: {needle[:60]}")
    p.write_text(s.replace(needle, replacement), encoding="utf-8")


def prepend(file, line):
    p = lib / file
    p.write_text(line + "\n" + p.read_text(encoding="utf-8"), encoding="utf-8")


def literal(value):
    # Dart supports these JSON-escaped strings. Escape dollar interpolation.
    return json.dumps(value, ensure_ascii=False).replace("$", r"\$")


local = {}
for row in (here / "catalog_ru.tsv").read_text(encoding="utf-8").splitlines():
    game_id, title, desc = row.split("\t")
    if game_id in local:
        raise RuntimeError(f"Duplicate game ID: {game_id}")
    local[game_id] = (title, desc)
ids = json.loads((here / "catalog_ids.json").read_text(encoding="utf-8"))
assert all(re.sub(r"(_ms|_starter|_standalone)+$", "", key) in local for key in ids)

overlay = lib / "jackbox_client"
overlay.mkdir(exist_ok=True)
shutil.copy2(here / "server_tools.dart", overlay)
shutil.copy2(here / "mod_tools.dart", overlay)
shutil.copy2(here / "update_tools.dart", overlay)

testdir = upstream / "test"
testdir.mkdir(exist_ok=True)
shutil.copy2(here / "workspace_test.dart", testdir / "jackbox_client_workspace_test.dart")

lines = [
    "// SPDX-License-Identifier: GPL-3.0-only",
    "class RussianCatalog {",
    f"static const ruImagesBase = {literal(WHATIF_RU_IMAGES_BASE)};",
    "static const russianCards = <String>{",
]
for card in WHATIF_RUSSIAN_CARDS:
    lines.append(f"  {literal(card)},")
lines += [
    "};",
    "static const entries = <String,List<String>>{",
]
for k, (title, desc) in local.items():
    lines.append(f"{literal(k)}: [{literal(title)}, {literal(desc)}],")
lines += [
    "};",
    "static List<String>? get(String id) => entries[id.replaceAll(RegExp(r'(_ms|_starter|_standalone)+$'), '')];",
    "static String title(String id,String fallback) => get(id)?[0] ?? fallback;",
    "static String description(String id,String fallback) => get(id)?[1] ?? fallback;",
    "static String normalizeAsset(String background) => background.startsWith('/') ? background.substring(1) : background;",
    "static bool hasRussianCard(String background) => russianCards.contains(normalizeAsset(background));",
    "static String cardUrl(String background, String fallbackUrl) {",
    "  final clean = normalizeAsset(background);",
    "  return russianCards.contains(clean) ? '$ruImagesBase/$clean' : fallbackUrl;",
    "}",
    "static String packDescription(String? desc) {",
    "  final raw = desc ?? '';",
    "  return raw.replaceAll('Year of release:', 'Год релиза:').replaceAll('Release year:', 'Год релиза:');",
    "}",
    "}",
]
(overlay / "russian_catalog.dart").write_text("\n".join(lines) + "\n", encoding="utf-8")

# Patch Russian ARB strings for clean Russian UI.
arb_path = upstream / "assets/l10n/app_ru.arb"
arb = json.loads(arb_path.read_text(encoding="utf-8"))
arb.update({
    "jackbox_utility": "Jackbox Client",
    "automatic_game_finder_description": (
        "Jackbox Client может автоматически найти установленные игры в Steam и Epic Games.\n"
        "Использовать автоматический поиск?"
    ),
    "sort_by": "Сортировка: {type}",
    "pack": "по паку",
    "name": "по названию",
    "stars": "по оценке",
    "players_number": "по игрокам",
    "game_type_versus": "Каждый за себя",
    "game_type_coop_description": "В этих играх участники действуют сообща, чтобы победить.",
    "patch_outdated": "{count, plural, one {Обновить перевод} other {Обновить переводы}}",
    "patch_not_installed": "{count, plural, one {Установить перевод} other {Установить переводы}}",
})
arb_path.write_text(json.dumps(arb, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

replace("app_configuration.dart", 'const String DEFAULT_APP_LANGUAGE = "en";', 'const String DEFAULT_APP_LANGUAGE = "ru";')
replace("app_configuration.dart", '"GITHUB": "https://github.com/AlexisL61/JackboxUtility"', '"GITHUB": "https://github.com/Basil-AS/jackbox_client"')

prepend("pages/main_container.dart", "import 'package:jackbox_patcher/jackbox_client/server_tools.dart';")
prepend("pages/main_container.dart", "import 'package:jackbox_patcher/jackbox_client/mod_tools.dart';")
prepend("pages/main_container.dart", "import 'package:jackbox_patcher/jackbox_client/update_tools.dart';")
replace("pages/main_container.dart", 'TranslationsHelper().changeLocale(Locale("en"));', 'TranslationsHelper().changeLocale(const Locale("ru"));')
replace("pages/main_container.dart", "locale: const Locale('en'),", "locale: const Locale('ru'),")
replace("pages/main_container.dart", '        if (FlavorConfig.instance.name == "BETA")', '''        if (!_loaded && !DeviceService.isWeb())
          Positioned(top: 18, right: 18, child: Row(children: [
            Button(
              onPressed: () => showDialog(context: context, builder: (_) => const UpdateTools()),
              child: const Text('Обновления'),
            ),
            const SizedBox(width: 8),
            FilledButton(
              onPressed: () => showDialog(context: context, builder: (_) => const ServerTools()),
              child: const Text('Серверы и контроллеры'),
            ),
          ])),
        if (!_loaded && !DeviceService.isWeb())
          Positioned(top: 18, left: 18, child: FilledButton(
            onPressed: () => showDialog(context: context, dismissWithEsc: false, builder: (_) => const ModTools()),
            child: const Text('Модификации'),
          )),
        if (FlavorConfig.instance.name == "BETA")''')

# Responsive desktop workspace: keep upstream library/patch/settings routes.
main = lib / "pages/main_container.dart"
src = main.read_text(encoding="utf-8")
start = src.index("  Widget _buildMenu() {")
end = src.index("  Widget _buildConnectedServer()", start)
src = src[:start] + """  Widget _buildMenu() {
    final theme = FluentTheme.of(context);
    final dark = theme.brightness == Brightness.dark;
    Widget tile(String title, String subtitle, String action, VoidCallback run, {bool primary=false}) {
      return Container(
        padding: const EdgeInsets.all(18),
        decoration: BoxDecoration(
          color: dark ? const Color(0xff202f38) : const Color(0xfff1f6f5),
          border: Border.all(color: dark ? const Color(0xff40535d) : const Color(0xffd0dedb)),
          borderRadius: BorderRadius.circular(14),
        ),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Text(title, style: const TextStyle(fontSize: 20, fontWeight: FontWeight.w600)),
          const SizedBox(height: 6),
          Text(subtitle, style: const TextStyle(fontSize: 13)),
          const SizedBox(height: 14),
          if(primary) FilledButton(onPressed: run, child: Text(action))
          else Button(onPressed: run, child: Text(action)),
        ]),
      );
    }
    return Center(child: ConstrainedBox(
      constraints: const BoxConstraints(maxWidth: 1000),
      child: Padding(padding: const EdgeInsets.symmetric(horizontal: 24),
        child: LayoutBuilder(builder: (context, limits) {
          final wide = limits.maxWidth >= 680;
          final cards = <Widget>[
            tile('Игры', 'Библиотека, поиск и запуск установленных игр.', 'Открыть библиотеку', () async {
              await Navigator.pushNamed(context, "/searchMenu");
              DiscordService().launchMenuPresence();
            }, primary: true),
            if(!DeviceService.isWeb() && APIService().cachedConfigurations?.getConfiguration("MAIN", "HIDE_PATCHER") != true)
              tile('Переводы', 'Русификаторы и обновления игровых ресурсов.', 'Открыть переводы', () async {
                await Navigator.pushNamed(context, "/patch");
                DiscordService().launchMenuPresence();
                if(mounted)setState((){});
              }),
            if(!DeviceService.isWeb())
              tile('Подключение', 'Топ серверов и контроллеров в одно нажатие.', 'Проверить подключение',
                () => showDialog(context: context, dismissWithEsc: false, builder: (_) => const ServerTools())),
            if(!DeviceService.isWeb())
              tile('Модификации', 'Каталог, локальная установка и безопасный откат.', 'Открыть моды',
                () => showDialog(context: context, dismissWithEsc: false, builder: (_) => const ModTools())),
          ];
          return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            Wrap(spacing: 12, runSpacing: 12, children: cards.map((card) =>
              SizedBox(width: wide ? (limits.maxWidth-12)/2 : limits.maxWidth, child: card)).toList()),
            const SizedBox(height: 14),
            if(!DeviceService.isWeb()) Wrap(spacing: 10, runSpacing: 8, children: [
              Button(child: const Text('Настройки лаунчера'), onPressed: () async {
                await Navigator.pushNamed(context, "/settings", arguments: UserData().packs);
                DiscordService().launchMenuPresence();
                if(mounted && APIService().cachedSelectedServer != null) {
                  setState((){_loaded=false;});
                  _load(false);
                }
              }),
              Button(child: const Text('Обновления'), onPressed: () {
                showDialog(context: context, dismissWithEsc: false, builder: (_) => const UpdateTools());
              }),
            ]),
            if(APIService().cachedServerMessage?.menuComponent != null)
              Padding(padding: const EdgeInsets.only(top: 18),
                child: CustomServerComponentWidgetFactory(component: APIService().cachedServerMessage!.menuComponent!)),
          ]);
        }),
      ),
    ));
  }

""" + src[end:]

# Use the original local application mark rather than remote catalog branding.
start = src.index("  Widget _buildTitle() {")
end = src.index("  Widget _buildLower()", start)
src = src[:start] + """  Widget _buildTitle() {
    return Row(mainAxisAlignment: MainAxisAlignment.center, children: [
      Image.asset("assets/logo.png", height: 66, width: 66),
      const SizedBox(width: 14),
      Flexible(child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        const Text('Jackbox Client', style: TextStyle(fontSize: 28, fontWeight: FontWeight.w600)),
        Text('Каталог: ${APIService().cachedSelectedServer?.name ?? "не выбран"}'),
      ])),
    ]);
  }

""" + src[end:]

needle = """? Column(children: [
                const Spacer(),
                _buildUpper(),
                _buildLower(),
                const Spacer(),
              ])"""
assert src.count(needle) == 1
src = src.replace(needle, """? SingleChildScrollView(child: Padding(
                padding: const EdgeInsets.symmetric(vertical: 22),
                child: Column(children: [_buildUpper(), _buildLower()]),
              ))""")
main.write_text(src, encoding="utf-8")

# Russify game models, pack descriptions and What If? Russian card images.
prepend("model/jackbox/jackbox_pack.dart", "import 'package:jackbox_patcher/jackbox_client/russian_catalog.dart';")
replace("model/jackbox/jackbox_pack.dart", "        description: json['description'],", "        description: RussianCatalog.packDescription(json['description']),")

prepend("model/jackbox/jackbox_game.dart", "import 'package:jackbox_patcher/jackbox_client/russian_catalog.dart';")
replace("model/jackbox/jackbox_game.dart", "  final String name;", "  final String name;\n  final String? originalName;")
replace("model/jackbox/jackbox_game.dart", "    required this.name,", "    required this.name,\n    this.originalName,")
replace("model/jackbox/jackbox_game.dart", "      name: json['name'],", "      name: RussianCatalog.title(json['id'], json['name']),\n      originalName: json['original_name'] ?? json['name'],")
replace(
    "model/jackbox/jackbox_game.dart",
    'return this.name.replaceAll(RegExp("[^a-zA-Z0-9 ]"), "");',
    'return (name + " " + (originalName ?? "")).replaceAll(RegExp(r"[^a-zA-Zа-яА-ЯёЁ0-9 ]"), "");',
)
replace("model/jackbox/jackbox_game.dart", '      "name": name,', '      "name": name,\n      "original_name": originalName,')

prepend("model/jackbox/game_info/jackbox_game_info.dart", "import 'package:jackbox_patcher/jackbox_client/russian_catalog.dart';")
for field, key in [("tagline", "tagline"), ("description", "description"), ("smallDescription", "small_description")]:
    replace("model/jackbox/game_info/jackbox_game_info.dart", f"{field}: json['{key}'],", f"{field}: RussianCatalog.description(gameId, json['{key}']),")

prepend("pages/search_ui/search_games.dart", "import 'package:jackbox_patcher/jackbox_client/russian_catalog.dart';")
replace(
    "pages/search_ui/search_games.dart",
    """                            Hero(
                                    tag: widget.game.game.id + "_image",
                                    child: CachedNetworkImage(
                                      colorBlendMode: !widget.pack.owned ? BlendMode.saturation : null,
                                      color: !widget.pack.owned ? Colors.black : null,
                                      imageUrl: APIService().assetLink(widget.game.game.background),
                                      fit: BoxFit.cover,
                                    )),""",
    """                            Hero(
                                    tag: widget.game.game.id + "_image",
                                    child: CachedNetworkImage(
                                      colorBlendMode: !widget.pack.owned ? BlendMode.saturation : null,
                                      color: !widget.pack.owned ? Colors.black : null,
                                      imageUrl: RussianCatalog.cardUrl(
                                        widget.game.game.background,
                                        APIService().assetLink(widget.game.game.background),
                                      ),
                                      errorWidget: (context, url, error) => CachedNetworkImage(
                                        colorBlendMode: !widget.pack.owned ? BlendMode.saturation : null,
                                        color: !widget.pack.owned ? Colors.black : null,
                                        imageUrl: APIService().assetLink(widget.game.game.background),
                                        fit: BoxFit.cover,
                                      ),
                                      fit: BoxFit.cover,
                                    )),
                            if (!RussianCatalog.hasRussianCard(widget.game.game.background))
                              IgnorePointer(
                                child: Opacity(
                                  opacity: (1 - opacity).clamp(0.0, 1.0),
                                  child: Align(
                                    alignment: Alignment.bottomLeft,
                                    child: Container(
                                      width: double.infinity,
                                      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
                                      decoration: BoxDecoration(
                                        gradient: LinearGradient(
                                          begin: Alignment.topCenter,
                                          end: Alignment.bottomCenter,
                                          colors: [Colors.transparent, Colors.black.withOpacity(0.82)],
                                        ),
                                      ),
                                      child: Text(
                                        widget.game.game.name,
                                        maxLines: 1,
                                        overflow: TextOverflow.ellipsis,
                                        style: const TextStyle(
                                          color: Colors.white,
                                          fontWeight: FontWeight.w700,
                                          fontSize: 13.5,
                                        ),
                                      ),
                                    ),
                                  ),
                                ),
                              ),""",
)

prepend("pages/game_ui/gameinfo.dart", "import 'package:jackbox_patcher/jackbox_client/russian_catalog.dart';")
replace(
    "pages/game_ui/gameinfo.dart",
    """                          child: CachedNetworkImage(
                            width: 300,
                            colorBlendMode: !viewModel.selectedUserPack.owned ? BlendMode.saturation : null,
                            color: !viewModel.selectedUserPack.owned ? Colors.black : null,
                            imageUrl: APIService().assetLink(viewModel.selectedUserGame.game.background),
                            fit: BoxFit.fitWidth,
                          ),""",
    """                          child: CachedNetworkImage(
                            width: 300,
                            colorBlendMode: !viewModel.selectedUserPack.owned ? BlendMode.saturation : null,
                            color: !viewModel.selectedUserPack.owned ? Colors.black : null,
                            imageUrl: RussianCatalog.cardUrl(
                              viewModel.selectedUserGame.game.background,
                              APIService().assetLink(viewModel.selectedUserGame.game.background),
                            ),
                            errorWidget: (context, url, error) => CachedNetworkImage(
                              width: 300,
                              colorBlendMode: !viewModel.selectedUserPack.owned ? BlendMode.saturation : null,
                              color: !viewModel.selectedUserPack.owned ? Colors.black : null,
                              imageUrl: APIService().assetLink(viewModel.selectedUserGame.game.background),
                              fit: BoxFit.fitWidth,
                            ),
                            fit: BoxFit.fitWidth,
                          ),""",
)

prepend("services/launcher/launchers/steam_pack_launcher.dart", "import 'package:jackbox_patcher/jackbox_client/server_tools.dart';")
replace("services/launcher/launchers/steam_pack_launcher.dart", '    await launchUrl(Uri.parse(', '''    final host = await ServerBridge.launchHost;
    if (host != null) {
      parameters = parameters.isEmpty ? "/-jbg.config serverUrl=$host" : "$parameters -jbg.config serverUrl=$host";
    }
    await launchUrl(Uri.parse(''')

prepend("services/launcher/launchers/native_pack_launcher.dart", "import 'package:jackbox_patcher/jackbox_client/server_tools.dart';")
replace("services/launcher/launchers/native_pack_launcher.dart", '''    String parameters = "";
    if (game != null && game.internalName != null && !useLoader(game)) {
      parameters =
          " -launchTo games%2F${game.internalName}%2F${game.internalName}.swf -jbg.config isBundle=false";
    }
    await Process.run("${userPack.path!}/${userPack.pack.executable}$parameters", [],
        workingDirectory: userPack.path);''', '''    final args = <String>[];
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
replace("main_release.dart", "import 'package:sentry_flutter/sentry_flutter.dart';", "")
p = lib / "main_release.dart"
s = p.read_text(encoding="utf-8")
start = s.index("  await SentryFlutter.init(")
p.write_text(s[:start] + "  runApp(MyApp());\n}\n", encoding="utf-8")

p = lib / "main_beta.dart"
s = p.read_text(encoding="utf-8").replace("import 'package:sentry_flutter/sentry_flutter.dart';", "")
start = s.index("  if (kDebugMode) {")
p.write_text(s[:start] + "  runApp(FlavorBanner(color: Colors.orange, child: const MyApp()));\n}\n", encoding="utf-8")

p = lib / "services/statistics/statistics_sender.dart"
p.write_text("class StatisticsSender { static Future<void> sendOpenApp() async {} }\n", encoding="utf-8")

p = lib / "services/audio/sfx_service.dart"
s = p.read_text(encoding="utf-8")
start = s.index("  Future<void> playSFX(")
s = s[:start] + "  Future<void> playSFX(SFX sfx) async {}\n}\n"
s = s.replace("import 'package:audioplayers/audioplayers.dart';", "")
s = s.replace("  late AudioPlayer player = AudioPlayer();", "")
s = s.replace("    player.onPlayerComplete.listen((event) {\n      isCurrentlyPlaying = false;\n    });", "")
p.write_text(s, encoding="utf-8")

p = upstream / "pubspec.yaml"
s = p.read_text(encoding="utf-8")
version = dict(line.split("=", 1) for line in (here.parent / "version.properties").read_text().splitlines() if "=" in line)
s = re.sub(r"(?m)^version: .+$", "version: " + version["versionName"] + "+" + version["versionCode"], s)
s = s.replace("    - assets/audios/sfx/default/\n", "")
s = re.sub(r"(?m)^  (sentry_flutter|audioplayers): .+\n", "", s)
p.write_text(s, encoding="utf-8")

# The upstream macOS lock describes older plugin versions; regenerate from pinned Dart dependencies.
(upstream / "macos/Podfile.lock").unlink(missing_ok=True)
p = upstream / "macos/Podfile"
s = p.read_text(encoding="utf-8").replace("platform :osx, '10.14'", "platform :osx, '11.0'")
p.write_text(s, encoding="utf-8")

p = upstream / "macos/Runner.xcodeproj/project.pbxproj"
s = p.read_text(encoding="utf-8")
s = re.sub(r"MACOSX_DEPLOYMENT_TARGET = 10\.(?:13|14|15);", "MACOSX_DEPLOYMENT_TARGET = 11.0;", s)
p.write_text(s, encoding="utf-8")

# Shared original controller mark, rasterized from the Android vector in the main project.
with zipfile.ZipFile(here / "branding.zip") as archive:
    for name in archive.namelist():
        target = upstream / name
        if not target.is_file():
            raise RuntimeError(f"Missing original branding target: {name}")
        target.write_bytes(archive.read(name))

p = upstream / "macos/Runner/Configs/AppInfo.xcconfig"
s = p.read_text(encoding="utf-8")
s = s.replace("PRODUCT_BUNDLE_IDENTIFIER = com.example.jackboxPatcher", "PRODUCT_BUNDLE_IDENTIFIER = org.jackboxcheck.launcher")
p.write_text(s, encoding="utf-8")

print(f"Applied launcher overlay; {len(local)} distinct localized IDs; {len(ids)} variants covered; {len(WHATIF_RUSSIAN_CARDS)} Russian What If? cards")
