// SPDX-License-Identifier: GPL-3.0-only
// Original extension for Jackbox Utility. No telemetry or shell command interpolation.
import 'dart:convert';
import 'dart:io';
import 'package:fluent_ui/fluent_ui.dart';
import 'package:file_picker/file_picker.dart';
import 'package:flutter/services.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:url_launcher/url_launcher.dart';

class ServerBridge {
  static const hosts = <String, String>{
    'klucva': 'jb-ecast.klucva.ru',
    'rujackbox': 'server.rujackbox.loamfy.com',
    'klucva-port': 'jb-ecast.klucva.ru:38203',
  };
  static const controllerHosts = <String, String>{
    'What If?': 'jackbox.fun',
    'Jackbox.RU': 'jackbox.ru',
    'The Box': 'jackbox.su',
    'Translate Guardians': 'jack.trgu.ru',
    'Jackbox Games': 'jackbox.tv',
  };
  static const labels = <String, String>{
    'default': 'Без переопределения',
    'auto': 'Автоматически · лучший API',
    'klucva': 'Клюква',
    'rujackbox': 'RuJackbox',
    'klucva-port': 'Клюква :38203',
  };

  static String get cli {
    final directory = File(Platform.resolvedExecutable).parent.path;
    return '$directory${Platform.pathSeparator}jackboxctl${Platform.isWindows ? '.exe' : ''}';
  }

  static Future<ProcessResult> run(List<String> args) {
    if (!File(cli).existsSync()) throw StateError('Не найден встроенный jackboxctl');
    return Process.run(cli, args, stdoutEncoding: utf8, stderrEncoding: utf8, runInShell: false)
        .timeout(const Duration(seconds: 90));
  }

  static Future<String> get mode async {
    final prefs = await SharedPreferences.getInstance();
    final value = prefs.getString('jackbox_client_backend') ?? 'default';
    return labels.containsKey(value) ? value : 'default';
  }

  static Future<void> setMode(String value) async {
    if (!labels.containsKey(value)) return;
    final prefs = await SharedPreferences.getInstance();
    await prefs.setString('jackbox_client_backend', value);
  }

  static Future<String> get controller async {
    final prefs = await SharedPreferences.getInstance();
    final value = prefs.getString('jackbox_client_controller') ?? 'What If?';
    return controllerHosts.containsKey(value) ? value : 'What If?';
  }

  static Future<void> setController(String value) async {
    if (!controllerHosts.containsKey(value)) return;
    await (await SharedPreferences.getInstance()).setString('jackbox_client_controller', value);
  }

  static Future<String?> get launchHost async {
    final selected = await mode;
    if (selected != 'auto') return hosts[selected];
    final result = await run(['test', '--json', '--samples', '2', '--timeout', '2', '--backends-only']);
    if (result.exitCode != 0) throw StateError('Не удалось проверить backend');
    final report = jsonDecode(result.stdout as String) as Map<String, dynamic>;
    final best = hosts[report['backend']];
    if (best == null) throw StateError('Нет доступного API; запуск отменён');
    return best;
  }
}

class ServerTools extends StatefulWidget {
  const ServerTools({super.key, this.runner});
  final Future<ProcessResult> Function(List<String>)? runner;

  @override
  State<ServerTools> createState() => _ServerToolsState();
}

class _ServerToolsState extends State<ServerTools> {
  static const roomBackends = <String, String>{
    'klucva': 'Клюква',
    'rujackbox': 'RuJackbox',
    'klucva-port': 'Клюква :38203',
    'official': 'Официальный Ecast',
    'official-legacy': 'Официальный Blobcast',
  };
  static const origins = <String, String>{
    'What If?': 'WI',
    'Jackbox.RU': 'RU',
    'The Box': 'The Box',
    'Translate Guardians': 'TrGu',
    'Jackbox Games': 'Official',
  };
  static const controllerNameById = <String, String>{
    'WI': 'What If?',
    'RU': 'Jackbox.RU',
    'The Box': 'The Box',
    'TrGu': 'Translate Guardians',
    'Official': 'Jackbox Games',
  };

  String controller = 'What If?';
  String mode = 'default';
  String status = '';
  String? recommended;
  String? checkedAt;
  Map<String, dynamic>? bestServer;
  Map<String, dynamic>? bestController;
  List<Map<String, dynamic>> rankedServers = [];
  List<Map<String, dynamic>> rankedControllers = [];
  List<dynamic> rows = [];
  List<Map<String, dynamic>> packs = [];
  int selectedPack = 0;
  Map<String, dynamic>? steamState;
  String? steamError;
  String? nativeRoot;
  Map<String, dynamic>? nativeState;
  String? nativeError;
  bool busy = false;
  bool showAdvanced = false;

  @override
  void initState() {
    super.initState();
    init();
  }

  Future<ProcessResult> run(List<String> args) =>
      widget.runner?.call(args) ?? ServerBridge.run(args);

  Future<void> init() async {
    final savedMode = await ServerBridge.mode;
    final savedController = await ServerBridge.controller;
    if (mounted) {
      setState(() {
        mode = savedMode;
        controller = savedController;
      });
    }
    try {
      final r = await run(['packs']);
      if (r.exitCode == 0 && mounted) {
        setState(() {
          packs = (jsonDecode(r.stdout as String) as List)
              .map((e) => Map<String, dynamic>.from(e as Map))
              .toList();
        });
      }
    } catch (_) {}
    await refreshSteam();
    final prefs = await SharedPreferences.getInstance();
    nativeRoot = prefs.getString('jackbox_native_root');
    if (nativeRoot != null) await refreshNative();
  }

  String get steamMode => mode == 'default' ? 'official' : mode;
  String get nativeMode => mode == 'auto' ? 'official' : steamMode;

  Future<void> refreshSteam() async {
    final requested = steamMode;
    try {
      final result = await run(['steam-status', requested]);
      if (result.exitCode != 0) throw StateError(result.stderr.toString());
      final value = Map<String, dynamic>.from(jsonDecode(result.stdout as String) as Map);
      if (mounted && requested == steamMode) setState(() {steamState = value; steamError = null;});
    } catch (e) {
      if (mounted && requested == steamMode) setState(() {steamState = null; steamError = e.toString();});
    }
  }

  Future<void> refreshNative() async {
    final root = nativeRoot;
    if (root == null) return;
    final requested = nativeMode;
    try {
      final result = await run(['native','status','--target',root,'--mode',requested]);
      if (result.exitCode != 0) throw StateError(result.stderr.toString());
      final value = Map<String,dynamic>.from(jsonDecode(result.stdout as String) as Map);
      if(mounted && nativeRoot==root && nativeMode==requested) setState((){nativeState=value;nativeError=null;});
    } catch(e) {
      if(mounted && nativeRoot==root && nativeMode==requested) setState((){nativeState=null;nativeError=e.toString();});
    }
  }

  Future<void> pickNative() async {
    final path = await FilePicker.platform.getDirectoryPath(dialogTitle:'Папка игры или .app');
    if (!mounted || path == null) return;
    setState((){nativeRoot=path;nativeState=null;nativeError=null;});
    await (await SharedPreferences.getInstance()).setString('jackbox_native_root',path);
    await refreshNative();
  }

  Future<void> applyNative(bool restore) async {
    final root=nativeRoot;
    if(root==null || (!restore && (mode=='auto'||mode=='default')))return;
    setState(()=>busy=true);
    try {
      final args=['--target',root,'--mode',nativeMode];
      final preview=await run(['native',restore?'plan-restore':'plan',...args]);
      if(preview.exitCode!=0) throw StateError(preview.stderr.toString());
      final plan=Map<String,dynamic>.from(jsonDecode(preview.stdout as String) as Map);
      if(!mounted)return;
      final rows=(plan['games'] as List);
      final yes=await showDialog<bool>(context:context,builder:(ctx)=>ContentDialog(
        title:Text(restore?'Откат конфигураций':'Изменить конфигурации игр'),
        content:SizedBox(width:560,height:260,child:SingleChildScrollView(child:Column(
          crossAxisAlignment:CrossAxisAlignment.start,children:[
            const Text('Закройте игры. Будут изменены только jbg.config.jet; резервная копия сохранится. Изменение ресурсов .app может нарушить подпись приложения.'),
            const SizedBox(height:8),
            ...rows.map((r)=>Text("${r['game']}: ${r['before']} → ${r['after']}")),
          ]))),
        actions:[Button(onPressed:()=>Navigator.pop(ctx,false),child:const Text('Отмена')),
          FilledButton(onPressed:()=>Navigator.pop(ctx,true),child:const Text('Игры закрыты · применить'))]));
      if(yes==true){
        final result=await run(['native',restore?'restore':'apply',...args,'--plan',plan['plan'] as String]);
        if(result.exitCode!=0)throw StateError(result.stderr.toString());
        if(mounted)setState(()=>status='Конфигурации игр проверены и сохранены.');
      }
    } catch(e){if(mounted)setState(()=>status='Ошибка изменения конфигураций: $e');}
    finally{await refreshNative();if(mounted)setState(()=>busy=false);}
  }

  Widget configurationCard() {
    final games=(steamState?['games'] as List? ?? []);
    final nativeGames=(nativeState?['games'] as List? ?? []);
    return Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
      const Text('Фактические настройки игр',style:TextStyle(fontSize:19,fontWeight:FontWeight.w600)),
      Text('Выбор сервера в лаунчере не изменяет Steam автоматически.'),
      const SizedBox(height:8),
      Text(steamState==null?'Steam: ${steamError==null?'проверяем…':'не удалось прочитать'}':
        "Steam: ${steamState!['configured']} из ${steamState!['total']} паков соответствуют выбранному режиму"),
      if(steamError!=null)Text(steamError!,maxLines:2,overflow:TextOverflow.ellipsis),
      ...games.map((r)=>Text("${r['configured']==true?'✓':'○'} ${r['name']} · ${r['actual']}${r['changed']==true?' · изменено вне лаунчера':''}")),
      const SizedBox(height:8),
      Wrap(spacing:8,runSpacing:8,children:[
        FilledButton(onPressed:busy?null:()=>applySteam(false,all:true),child:const Text('Применить ко всем Steam')),
        Button(onPressed:busy?null:refreshSteam,child:const Text('Перепроверить Steam')),
        Button(onPressed:busy?null:()=>applySteam(true,all:true),child:const Text('Откатить Steam')),
      ]),
      const SizedBox(height:12),
      const Text('Нативные игры / macOS .app',style:TextStyle(fontWeight:FontWeight.w600)),
      Text(nativeRoot??'Выберите папку установленного пака или пакет приложения.',maxLines:2,overflow:TextOverflow.ellipsis),
      if(nativeState!=null)Text("Конфигурации: ${nativeState!['configured']} из ${nativeState!['total']}"),
      if(nativeError!=null)Text(nativeError!,maxLines:2,overflow:TextOverflow.ellipsis),
      ...nativeGames.map((r)=>Text("${r['configured']==true?'✓':'○'} ${r['game']} · ${r['actual']}")),
      const SizedBox(height:6),
      Wrap(spacing:8,runSpacing:8,children:[
        Button(onPressed:busy?null:pickNative,child:const Text('Выбрать пак / .app')),
        FilledButton(onPressed:busy||nativeRoot==null||mode=='auto'||mode=='default'?null:()=>applyNative(false),child:const Text('Применить к играм')),
        Button(onPressed:busy||nativeRoot==null?null:()=>applyNative(true),child:const Text('Откатить')),
      ])
    ]);
  }

  void _parseScanResult(Map<String, dynamic> parsed) {
    rows = (parsed['rows'] as List<dynamic>? ?? []);
    recommended = parsed['backend'] as String?;

    if (parsed['ranked_servers'] is List) {
      rankedServers = (parsed['ranked_servers'] as List)
          .map((e) => Map<String, dynamic>.from(e as Map))
          .toList();
    } else {
      rankedServers = _synthesizeServers(rows);
    }

    if (parsed['ranked_controllers'] is List) {
      rankedControllers = (parsed['ranked_controllers'] as List)
          .map((e) => Map<String, dynamic>.from(e as Map))
          .toList();
    } else {
      rankedControllers = _synthesizeControllers(rows, parsed['controllers']);
    }

    bestServer = parsed['best_server'] is Map
        ? Map<String, dynamic>.from(parsed['best_server'] as Map)
        : (rankedServers.isNotEmpty ? rankedServers.first : null);

    bestController = parsed['best_controller'] is Map
        ? Map<String, dynamic>.from(parsed['best_controller'] as Map)
        : (rankedControllers.isNotEmpty ? rankedControllers.first : null);
  }

  List<Map<String, dynamic>> _synthesizeServers(List<dynamic> rawRows) {
    final result = <Map<String, dynamic>>[];
    int rank = 1;
    for (final r in rawRows) {
      if (r is Map && r['group'] == 'backend') {
        final good = (r['good'] as num?)?.toInt() ?? 0;
        final n = (r['n'] as num?)?.toInt() ?? 0;
        result.add({
          'rank': rank++,
          'id': r['name']?.toString() ?? 'klucva',
          'label': ServerBridge.labels[r['name']] ?? r['name']?.toString() ?? 'Сервер',
          'host': r['host']?.toString() ?? '',
          'p50': r['median'],
          'good': good,
          'n': n,
          'api_verified': r['kind'] == 'api' && good == n && n > 0,
          'available': good == n && n > 0,
          'status': good == n && n > 0 ? 'API стабилен' : 'Недоступен',
        });
      }
    }
    return result;
  }

  List<Map<String, dynamic>> _synthesizeControllers(List<dynamic> rawRows, dynamic compatRaw) {
    final compat = compatRaw is List ? compatRaw.map((e) => e.toString()).toSet() : <String>{};
    final result = <Map<String, dynamic>>[];
    int rank = 1;
    for (final r in rawRows) {
      if (r is Map && r['group'] == 'controller') {
        final id = r['name']?.toString() ?? '';
        final good = (r['good'] as num?)?.toInt() ?? 0;
        final n = (r['n'] as num?)?.toInt() ?? 0;
        result.add({
          'rank': rank++,
          'id': id,
          'label': controllerNameById[id] ?? id,
          'host': r['host']?.toString() ?? '',
          'p50': r['median'],
          'good': good,
          'n': n,
          'available': good == n && n > 0,
          'compatible': compat.contains(id),
          'official': id == 'Official',
          'status': good == n && n > 0 ? 'Стабильно' : 'Недоступен',
        });
      }
    }
    return result;
  }

  Future<void> scan() async {
    setState(() {
      busy = true;
      status = 'Проверяем серверы и контроллеры…';
    });
    try {
      final result = await run(['test', '--json', '--samples', '3']);
      if (result.exitCode != 0) throw StateError(result.stderr.toString());
      final parsed = jsonDecode(result.stdout as String) as Map<String, dynamic>;
      if (mounted) {
        setState(() {
          _parseScanResult(parsed);
          status = '';
          final now = DateTime.now();
          checkedAt =
              '${now.hour.toString().padLeft(2, '0')}:${now.minute.toString().padLeft(2, '0')}';
        });
      }
    } catch (error) {
      if (mounted) setState(() => status = 'Ошибка проверки: $error');
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> selectMode(String value) async {
    final target = ServerBridge.labels.containsKey(value) ? value : 'default';
    await ServerBridge.setMode(target);
    if (mounted) {
      setState(() {
        mode = target;
        status = 'Выбран сервер для запуска игр: ${ServerBridge.labels[target]}. Steam ещё не изменён.';
        steamState=null; nativeState=null;
      });
    }
    await refreshSteam();
    await refreshNative();
  }

  Future<void> selectControllerByName(String name) async {
    if (!ServerBridge.controllerHosts.containsKey(name)) return;
    await ServerBridge.setController(name);
    if (mounted) {
      setState(() {
        controller = name;
        status = 'Выбран контроллер: $name (${ServerBridge.controllerHosts[name]}).';
      });
    }
  }

  Future<void> openHost(String host) async {
    final ok = await launchUrl(Uri.parse('https://$host/'), mode: LaunchMode.externalApplication);
    if (mounted && !ok) setState(() => status = 'Не удалось открыть https://$host/.');
  }

  Future<void> applySteam(bool restore,{bool all=false}) async {
    setState(() {
      busy = true;
      status = 'Готовим предварительный просмотр…';
    });
    final args = <String>[
      ...(restore ? ['restore'] : ['set', mode == 'default' ? 'official' : mode]),
      if (!all && selectedPack != 0) ...['--pack', selectedPack.toString()],
    ];
    try {
      final preview = await run([...args, '--dry-run']);
      if (preview.exitCode != 0) throw StateError(preview.stderr.toString());
      if (!mounted) return;
      final confirmed = await showDialog<bool>(
        context: context,
        builder: (ctx) => ContentDialog(
          title: Text(restore ? 'Откат параметров Steam' : 'Изменить параметры Steam'),
          content: SizedBox(
            width: 540,
            height: 230,
            child: SingleChildScrollView(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Text('Закройте Steam перед применением.'),
                  const SizedBox(height: 8),
                  Text(preview.stdout.toString()),
                ],
              ),
            ),
          ),
          actions: [
            Button(child: const Text('Отмена'), onPressed: () => Navigator.pop(ctx, false)),
            FilledButton(
              child: const Text('Steam закрыт · применить'),
              onPressed: () => Navigator.pop(ctx, true),
            ),
          ],
        ),
      );
      if (confirmed == true) {
        final result = await run(args);
        if (result.exitCode != 0) throw StateError(result.stderr.toString());
        if (mounted) {
          setState(() {
            status = 'Готово. ${result.stdout.toString().trim()}';
          });
        }
      } else if (mounted) {
        setState(() => status = 'Отменено; настройки Steam не изменены.');
      }
    } catch (error) {
      if (mounted) setState(() => status = 'Ошибка: $error');
    } finally {
      await refreshSteam();
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> checkRoom() async {
    final code = TextEditingController();
    String room = roomBackends.containsKey(mode) ? mode : (recommended ?? 'klucva');
    final selection = await showDialog<List<String>>(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, localSet) => ContentDialog(
          title: const Text('Проверить свою комнату'),
          content: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Text('Код с экрана игры'),
              const SizedBox(height: 6),
              TextBox(
                controller: code,
                placeholder: 'ABCD',
                maxLength: 4,
                inputFormatters: [FilteringTextInputFormatter.allow(RegExp('[A-Za-z]'))],
                onChanged: (_) => localSet(() {}),
              ),
              const SizedBox(height: 12),
              ComboBox<String>(
                value: room,
                items: roomBackends.entries
                    .map((e) => ComboBoxItem(value: e.key, child: Text(e.value)))
                    .toList(),
                onChanged: (v) {
                  if (v != null) localSet(() => room = v);
                },
              ),
            ],
          ),
          actions: [
            Button(onPressed: () => Navigator.pop(ctx), child: const Text('Отмена')),
            FilledButton(
              onPressed: RegExp(r'^[A-Za-z]{4}$').hasMatch(code.text)
                  ? () => Navigator.pop(ctx, [room, code.text.toUpperCase()])
                  : null,
              child: const Text('Проверить'),
            ),
          ],
        ),
      ),
    );
    code.dispose();
    if (selection == null || !mounted) return;
    setState(() {
      busy = true;
      status = 'Проверяем комнату…';
    });
    try {
      final result = await run([
        'room',
        selection[1],
        '--backend',
        selection[0],
        '--controller',
        origins[controller] ?? 'WI',
      ]);
      if (result.exitCode != 0) throw StateError(result.stderr.toString());
      if (mounted) setState(() => status = result.stdout.toString().trim());
    } catch (e) {
      if (mounted) setState(() => status = 'Ошибка проверки комнаты: $e');
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  String _ms(dynamic value) => value is num ? '${value.toStringAsFixed(0)} мс' : '—';

  String get _textReport {
    final buf = StringBuffer('Jackbox Client — топ серверов и контроллеров\n');
    if (bestServer != null) {
      buf.writeln('Лучший сервер: ${bestServer!['label']} (${bestServer!['host']}) · ${_ms(bestServer!['p50'])}');
    }
    if (bestController != null) {
      buf.writeln('Лучший контроллер: ${bestController!['label']} (${bestController!['host']}) · ${_ms(bestController!['p50'])}');
    }
    buf.writeln('\nТоп серверов:');
    for (final s in rankedServers) {
      buf.writeln('#${s['rank']} ${s['label']} (${s['host']}) · ${_ms(s['p50'])} · ${s['status']}');
    }
    buf.writeln('\nТоп контроллеров:');
    for (final c in rankedControllers) {
      buf.writeln('#${c['rank']} ${c['label']} (${c['host']}) · ${_ms(c['p50'])} · ${c['status']}');
    }
    return buf.toString().trim();
  }

  @override
  Widget build(BuildContext context) {
    final dark = FluentTheme.of(context).brightness == Brightness.dark;
    final surface = dark ? const Color(0xff1e2d35) : const Color(0xfff4f8f7);
    final cardBg = dark ? const Color(0xff23343d) : const Color(0xffffffff);
    final border = dark ? const Color(0xff374c56) : const Color(0xffd0dedb);
    final goodColor = dark ? const Color(0xff79ddb8) : const Color(0xff116e52);
    final warnColor = dark ? const Color(0xffffb878) : const Color(0xff9a4a0b);
    final ctrlAccent = dark ? const Color(0xff7fc4ff) : const Color(0xff1565c0);
    final mutedText = dark ? const Color(0xffa7bcc6) : const Color(0xff526770);
    final hasResults = rankedServers.isNotEmpty || rankedControllers.isNotEmpty;

    Widget pill(String text, Color color) => Container(
          padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
          decoration: BoxDecoration(
            color: color.withValues(alpha: 0.14),
            borderRadius: BorderRadius.circular(999),
          ),
          child: Text(text, style: TextStyle(fontSize: 12, fontWeight: FontWeight.w600, color: color)),
        );

    Widget heroCard({
      required String badge,
      required Color accent,
      required Map<String, dynamic>? item,
      required String emptyTitle,
      required String emptySub,
      required List<Widget> actions,
    }) {
      return Container(
        padding: const EdgeInsets.all(16),
        decoration: BoxDecoration(
          color: cardBg,
          border: Border.all(color: item != null ? accent.withValues(alpha: 0.65) : border, width: 1.4),
          borderRadius: BorderRadius.circular(14),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Text(badge, style: TextStyle(fontSize: 11, fontWeight: FontWeight.w700, letterSpacing: 0.8, color: accent)),
                const Spacer(),
                if (item != null) pill(_ms(item['p50']), accent),
              ],
            ),
            const SizedBox(height: 8),
            Text(
              item?['label']?.toString() ?? emptyTitle,
              style: const TextStyle(fontSize: 20, fontWeight: FontWeight.w700),
              overflow: TextOverflow.ellipsis,
            ),
            const SizedBox(height: 2),
            Text(
              item != null
                  ? '${item['host']} · ${item['status']} (${item['good']}/${item['n']})'
                  : emptySub,
              style: TextStyle(fontSize: 12.5, color: mutedText),
              overflow: TextOverflow.ellipsis,
            ),
            if (actions.isNotEmpty) ...[
              const SizedBox(height: 12),
              Wrap(spacing: 8, runSpacing: 6, children: actions),
            ],
          ],
        ),
      );
    }

    Widget serverRow(Map<String, dynamic> s) {
      final id = s['id']?.toString() ?? '';
      final ok = s['available'] == true;
      final isSelected = mode == id || (mode == 'default' && s['official'] == true);
      final canSelect = ServerBridge.labels.containsKey(id) || s['official'] == true;
      final badgeColor = s['api_verified'] == true ? goodColor : (ok ? warnColor : mutedText);
      return Container(
        margin: const EdgeInsets.only(bottom: 7),
        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
        decoration: BoxDecoration(
          color: cardBg,
          border: Border.all(color: isSelected ? goodColor : border),
          borderRadius: BorderRadius.circular(10),
        ),
        child: Row(
          children: [
            SizedBox(
              width: 28,
              child: Text(
                '#${s['rank']}',
                style: TextStyle(fontWeight: FontWeight.w700, color: s['rank'] == 1 && ok ? goodColor : mutedText),
              ),
            ),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(s['label'].toString(), style: const TextStyle(fontWeight: FontWeight.w600), overflow: TextOverflow.ellipsis),
                  Text('${s['host']} · ${s['status']}', style: TextStyle(fontSize: 12, color: mutedText), overflow: TextOverflow.ellipsis),
                ],
              ),
            ),
            const SizedBox(width: 8),
            pill(_ms(s['p50']), badgeColor),
            if (canSelect) ...[
              const SizedBox(width: 8),
              Button(
                onPressed: busy ? null : () => selectMode(s['official'] == true ? 'default' : id),
                child: Text(isSelected ? 'Выбран' : 'Выбрать'),
              ),
            ],
          ],
        ),
      );
    }

    Widget controllerRow(Map<String, dynamic> c) {
      final label = c['label']?.toString() ?? '';
      final host = c['host']?.toString() ?? '';
      final ok = c['available'] == true;
      final compat = c['compatible'] == true;
      final badgeColor = ok ? ctrlAccent : mutedText;
      final subtitle = compat
          ? '$host · совместим'
          : (c['official'] == true ? '$host · официальный' : '$host · ${c['status']}');
      return Container(
        margin: const EdgeInsets.only(bottom: 7),
        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
        decoration: BoxDecoration(
          color: cardBg,
          border: Border.all(color: controller == label ? ctrlAccent : border),
          borderRadius: BorderRadius.circular(10),
        ),
        child: Row(
          children: [
            SizedBox(
              width: 28,
              child: Text(
                '#${c['rank']}',
                style: TextStyle(fontWeight: FontWeight.w700, color: c['rank'] == 1 && ok ? ctrlAccent : mutedText),
              ),
            ),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(label, style: const TextStyle(fontWeight: FontWeight.w600), overflow: TextOverflow.ellipsis),
                  Text(subtitle, style: TextStyle(fontSize: 12, color: mutedText), overflow: TextOverflow.ellipsis),
                ],
              ),
            ),
            const SizedBox(width: 8),
            pill(_ms(c['p50']), badgeColor),
            const SizedBox(width: 8),
            Button(
              onPressed: () {
                selectControllerByName(label);
                openHost(host);
              },
              child: const Text('Открыть'),
            ),
          ],
        ),
      );
    }

    final bestSrvId = bestServer?['id']?.toString() ?? '';
    final bestCtrlLabel = bestController?['label']?.toString() ?? '';
    final bestCtrlHost = bestController?['host']?.toString() ?? '';

    return ContentDialog(
      constraints: const BoxConstraints(maxWidth: 980, maxHeight: 780),
      title: const Text('Серверы и контроллеры'),
      content: SizedBox(
        width: 920,
        child: SingleChildScrollView(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Container(
                width: double.infinity,
                padding: const EdgeInsets.all(14),
                decoration: BoxDecoration(
                  color: surface,
                  border: Border.all(color: border),
                  borderRadius: BorderRadius.circular(12),
                ),
                child: Wrap(
                  spacing: 12,
                  runSpacing: 10,
                  alignment: WrapAlignment.spaceBetween,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    FilledButton(
                      onPressed: busy ? null : scan,
                      child: Padding(
                        padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 4),
                        child: Text(
                          hasResults ? 'Повторить проверку' : 'Проверить серверы и контроллеры',
                          style: const TextStyle(fontWeight: FontWeight.w600),
                        ),
                      ),
                    ),
                    Column(
                      crossAxisAlignment: CrossAxisAlignment.end,
                      children: [
                        Text(
                          'Активно: ${ServerBridge.labels[mode] ?? mode} · $controller',
                          style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w600),
                        ),
                        if (checkedAt != null)
                          Text('Замер в $checkedAt', style: TextStyle(fontSize: 12, color: mutedText)),
                      ],
                    ),
                  ],
                ),
              ),
              if (busy) ...[
                const SizedBox(height: 10),
                const ProgressBar(),
              ],
              const SizedBox(height: 14),
              if (!hasResults)
                Container(
                  width: double.infinity,
                  padding: const EdgeInsets.symmetric(vertical: 34, horizontal: 20),
                  decoration: BoxDecoration(
                    color: surface,
                    border: Border.all(color: border),
                    borderRadius: BorderRadius.circular(12),
                  ),
                  child: Column(
                    children: [
                      const Text(
                        'Нажмите «Проверить серверы и контроллеры»',
                        style: TextStyle(fontSize: 17, fontWeight: FontWeight.w600),
                      ),
                      const SizedBox(height: 6),
                      Text(
                        'За пару секунд покажем лучший сервер, лучший совместимый контроллер и рейтинг всех адресов.',
                        textAlign: TextAlign.center,
                        style: TextStyle(fontSize: 13, color: mutedText),
                      ),
                    ],
                  ),
                )
              else ...[
                LayoutBuilder(
                  builder: (context, limits) {
                    final wide = limits.maxWidth >= 640;
                    final srvHero = heroCard(
                      badge: 'ЛУЧШИЙ СЕРВЕР',
                      accent: goodColor,
                      item: bestServer,
                      emptyTitle: 'Нет доступного сервера',
                      emptySub: 'Повторите проверку или выберите вручную ниже.',
                      actions: bestServer == null
                          ? []
                          : [
                              FilledButton(
                                onPressed: busy ? null : () => selectMode(bestSrvId),
                                child: Text(mode == bestSrvId ? '✓ Выбран для игр' : 'Выбрать сервер'),
                              ),
                              Button(
                                onPressed: () async {
                                  await Clipboard.setData(
                                    ClipboardData(text: '-jbg.config serverUrl=${bestServer!['host']}'),
                                  );
                                  if (mounted) setState(() => status = 'Параметр Steam скопирован.');
                                },
                                child: const Text('Скопировать для Steam'),
                              ),
                            ],
                    );
                    final ctrlHero = heroCard(
                      badge: 'ЛУЧШИЙ КОНТРОЛЛЕР',
                      accent: ctrlAccent,
                      item: bestController,
                      emptyTitle: 'Контроллер не подобран',
                      emptySub: 'Выберите контроллер вручную из списка ниже.',
                      actions: bestController == null
                          ? []
                          : [
                              FilledButton(
                                onPressed: () {
                                  selectControllerByName(bestCtrlLabel);
                                  openHost(bestCtrlHost);
                                },
                                child: const Text('Открыть сайт'),
                              ),
                              Button(
                                onPressed: () => selectControllerByName(bestCtrlLabel),
                                child: Text(controller == bestCtrlLabel ? '✓ Выбран' : 'Выбрать'),
                              ),
                            ],
                    );
                    if (wide) {
                      return Row(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Expanded(child: srvHero),
                          const SizedBox(width: 12),
                          Expanded(child: ctrlHero),
                        ],
                      );
                    }
                    return Column(children: [srvHero, const SizedBox(height: 10), ctrlHero]);
                  },
                ),
                const SizedBox(height: 16),
                LayoutBuilder(
                  builder: (context, limits) {
                    final wide = limits.maxWidth >= 640;
                    final serversCol = Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        const Text('Топ игровых серверов', style: TextStyle(fontSize: 15, fontWeight: FontWeight.w700)),
                        const SizedBox(height: 8),
                        ...rankedServers.map(serverRow),
                      ],
                    );
                    final controllersCol = Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        const Text('Топ контроллеров', style: TextStyle(fontSize: 15, fontWeight: FontWeight.w700)),
                        const SizedBox(height: 8),
                        ...rankedControllers.map(controllerRow),
                      ],
                    );
                    if (wide) {
                      return Row(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Expanded(child: serversCol),
                          const SizedBox(width: 14),
                          Expanded(child: controllersCol),
                        ],
                      );
                    }
                    return Column(children: [serversCol, const SizedBox(height: 12), controllersCol]);
                  },
                ),
              ],
              const SizedBox(height: 12),
              configurationCard(),
              const SizedBox(height: 12),
              Button(
                onPressed: () => setState(() => showAdvanced = !showAdvanced),
                child: Text(showAdvanced ? 'Скрыть дополнительно ▲' : 'Дополнительно (Steam, комната, режим) ▾'),
              ),
              if (showAdvanced) ...[
                const SizedBox(height: 10),
                Container(
                  width: double.infinity,
                  padding: const EdgeInsets.all(14),
                  decoration: BoxDecoration(
                    color: surface,
                    border: Border.all(color: border),
                    borderRadius: BorderRadius.circular(12),
                  ),
                  child: Wrap(
                    spacing: 10,
                    runSpacing: 10,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: [
                      SizedBox(
                        width: 240,
                        child: ComboBox<String>(
                          isExpanded: true,
                          value: mode,
                          items: ServerBridge.labels.entries
                              .map((e) => ComboBoxItem(value: e.key, child: Text(e.value)))
                              .toList(),
                          onChanged: busy ? null : (v) => v != null ? selectMode(v) : null,
                        ),
                      ),
                      SizedBox(
                        width: 210,
                        child: ComboBox<int>(
                          isExpanded: true,
                          value: selectedPack,
                          items: [
                            const ComboBoxItem(value: 0, child: Text('Все паки Steam')),
                            ...packs.map(
                              (p) => ComboBoxItem(
                                value: p['number'] as int,
                                child: Text(p['name'].toString()),
                              ),
                            ),
                          ],
                          onChanged: busy ? null : (v) => v != null ? setState(() => selectedPack = v) : null,
                        ),
                      ),
                      Button(onPressed: busy ? null : () => applySteam(false), child: const Text('Настроить Steam…')),
                      Button(onPressed: busy ? null : () => applySteam(true), child: const Text('Сбросить Steam…')),
                      Button(onPressed: busy ? null : checkRoom, child: const Text('Проверить комнату')),
                    ],
                  ),
                ),
              ],
              if (status.isNotEmpty) ...[
                const SizedBox(height: 10),
                Text(status, style: TextStyle(fontSize: 12.5, color: mutedText)),
              ],
            ],
          ),
        ),
      ),
      actions: [
        if (hasResults)
          Button(
            onPressed: () async {
              await Clipboard.setData(ClipboardData(text: _textReport));
              if (mounted) setState(() => status = 'Топ серверов и контроллеров скопирован.');
            },
            child: const Text('Скопировать отчёт'),
          ),
        Button(onPressed: busy ? null : () => Navigator.pop(context), child: const Text('Закрыть')),
      ],
    );
  }
}
