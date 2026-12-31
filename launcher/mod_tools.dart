// SPDX-License-Identifier: GPL-3.0-only
// The mod manager imports only local files supplied by the user.
import 'dart:convert';
import 'dart:io';
import 'package:fluent_ui/fluent_ui.dart';
import 'package:file_picker/file_picker.dart';
import 'package:url_launcher/url_launcher.dart';
import 'server_tools.dart';

class ModTools extends StatefulWidget {
  const ModTools({super.key});
  @override
  State<ModTools> createState() => _ModToolsState();
}

class _ModToolsState extends State<ModTools> {
  List<Map<String,dynamic>> catalog = [];
  Map<String,dynamic>? mod;
  String? target, source;
  Map<String,dynamic>? installed, plan;
  bool busy = true;
  String message = 'Загружаем каталог…';

  Future<dynamic> call(List<String> args) async {
    if (!File(ServerBridge.cli).existsSync()) throw StateError('Не найден встроенный jackboxctl');
    // Do not time out a running file transaction; its journal supports recovery.
    final result = await Process.run(ServerBridge.cli, ['mods', ...args],
        stdoutEncoding: utf8, stderrEncoding: utf8, runInShell: false);
    if (result.exitCode != 0) throw StateError(result.stderr.toString().trim());
    return jsonDecode(result.stdout as String);
  }

  @override
  void initState() {
    super.initState();
    load();
  }

  Future<void> load() async {
    try {
      final rows = (await call(['catalog']) as List).map((e) => Map<String,dynamic>.from(e as Map)).toList();
      if (!mounted) return;
      setState(() {
        catalog = rows;
        busy = false;
        message = 'Выберите модификацию.';
      });
      if (rows.isNotEmpty) await select(rows.first);
    } catch (e) {
      if (mounted) setState(() { busy = false; message = e.toString(); });
    }
  }

  Future<void> select(Map<String,dynamic> item) async {
    final paths = (item['targets'] as List).cast<String>();
    setState(() {
      mod = item; target = paths.length == 1 ? paths.single : null;
      source = null; installed = null; plan = null;
      message = item['managed'] == true ? 'Выберите папку игры и локальный архив.' : 'Установка по инструкции автора.';
    });
    if (target != null) await refresh();
  }

  List<String> get args => [mod!['id'] as String, '--target',target!];
  bool get managed => mod?['managed'] == true;
  bool get canInstall => managed && target != null && source != null &&
      installed?['status'] == 'not_managed';

  Future<void> refresh() async {
    if (!managed || target == null) return;
    setState(() { busy = true; plan = null; installed = null; });
    try {
      final state = Map<String,dynamic>.from(await call(['status', ...args]) as Map);
      if (mounted) setState(() {
        installed = state;
        message = switch(state['status']) {
          'installed' => 'Модификация установлена менеджером.',
          'pending' => 'Операция была прервана. Восстановите файлы.',
          'changed' => 'Файлы изменились извне. Автоматический откат заблокирован.',
          _ => 'Нет управляемого мода. Уже установленные вручную моды не определяются.',
        };
      });
    } catch (e) {
      if (mounted) setState(() => message = e.toString());
    } finally { if (mounted) setState(() => busy = false); }
  }

  Future<void> chooseTarget() async {
    final path = await FilePicker.platform.getDirectoryPath(dialogTitle: 'Папка games/${mod!['game']}');
    if (!mounted || path == null) return;
    setState(() { target = path; plan = null; installed = null; });
    await refresh();
  }
  Future<void> chooseSource(bool folder) async {
    final path = folder
        ? await FilePicker.platform.getDirectoryPath(dialogTitle:'Распакованная папка мода')
        : (await FilePicker.platform.pickFiles(type:FileType.custom,allowedExtensions:['zip'],allowMultiple:false,dialogTitle:'ZIP от автора'))?.files.single.path;
    if (mounted && path != null) setState(() { source = path; plan = null; message = 'Проверьте архив перед установкой.'; });
  }

  Future<void> preview() async {
    setState(() { busy = true; plan = null; message = 'Проверяем содержимое и хеши…'; });
    try {
      final data = Map<String,dynamic>.from(await call(['plan', ...args,'--source',source!]) as Map);
      if (mounted) setState(() { plan = data; message = 'Проверка завершена. Файлы игры ещё не изменены.'; });
    } catch (e) { if (mounted) setState(() => message = e.toString()); }
    finally { if (mounted) setState(() => busy = false); }
  }

  Future<void> change(bool restore) async {
    final approved = await showDialog<bool>(context:context,builder:(ctx)=>ContentDialog(
      title:Text(restore?'Восстановить файлы?':'Установить мод?'),
      content:Text(restore
        ? 'Закройте игру. Будут восстановлены файлы, сохранённые перед установкой этого мода. Внешние изменения блокируют откат.'
        : 'Закройте игру и проверьте, что архив получен у автора для вашей версии пака. Моды могут содержать игровой код; совместимость с установленным русификатором не гарантирована. Исходные файлы будут сохранены.'),
      actions:[Button(onPressed:()=>Navigator.pop(ctx,false),child:const Text('Отмена')),
        FilledButton(onPressed:()=>Navigator.pop(ctx,true),child:const Text('Игра закрыта · продолжить'))]));
    if (approved != true || !mounted) return;
    setState(() { busy = true; message = restore?'Восстанавливаем…':'Создаём резервную копию и устанавливаем…'; });
    try {
      await call(restore?['restore',...args]:['install',...args,'--source',source!,'--plan',plan!['plan'] as String]);
      if (mounted) await refresh();
    } catch (e) {
      if (mounted) setState(() { plan = null; message = e.toString(); });
    } finally { if (mounted) setState(() => busy = false); }
  }

  Future<void> openPage(String key) async {
    if (mod == null) return;
    try {
      if (!await launchUrl(Uri.parse(mod![key] as String),mode:LaunchMode.externalApplication))
        throw StateError('Не удалось открыть источник.');
    } catch (e) { if (mounted) setState(() => message = e.toString()); }
  }

  @override
  Widget build(BuildContext context) {
    final current = mod;
    final canRestore = managed && target != null && installed?['mod'] == current?['id'] &&
      ['installed','pending'].contains(installed?['status']);
    final paths = (current?['targets'] as List? ?? []).cast<String>();
    return ContentDialog(
      constraints:const BoxConstraints(maxWidth:920,maxHeight:730),
      title:const Text('Модификации'),
      content:SizedBox(width:816,height:560,child:Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
        if (catalog.isNotEmpty) ComboBox<String>(isExpanded:true,value:current?['id'] as String?,
          items:catalog.map((m)=>ComboBoxItem<String>(value:m['id'] as String,
            child:Text('${m['title']}  ·  ${m['pack']}  ·  ${m['language']}'))).toList(),
          onChanged:busy?null:(v){if(v!=null)select(catalog.firstWhere((m)=>m['id']==v));}),
        const SizedBox(height:12),
        Expanded(child:ListView(children:[
          if (current != null) ...[
            Text(current['title'].toString(),style:const TextStyle(fontSize:20,fontWeight:FontWeight.w600)),
            Text('${current['pack']} · ${current['author']} · ${current['language']}'),
            const SizedBox(height:8),
            Text(current['description'].toString()),
            Text(current['notes'].toString()),
            const SizedBox(height:10),
            Wrap(spacing:8,runSpacing:8,children:[
              FilledButton(onPressed:busy?null:()=>openPage('source'),child:const Text('Источник мода')),
              Button(onPressed:busy?null:()=>openPage('guide'),child:const Text('Руководство')),
            ]),
          ],
          if (managed) ...[
            const SizedBox(height:16),
            const Text('Папка установленной игры',style:TextStyle(fontWeight:FontWeight.w600)),
            if (paths.isNotEmpty) Wrap(spacing:8,runSpacing:8,children:paths.map((p)=>Button(
              onPressed:busy?null:()async{setState((){target=p;plan=null;installed=null;});await refresh();},
              child:Text(paths.length==1?'Найдено в Steam':'Steam: ${paths.indexOf(p)+1}'))).toList()),
            const SizedBox(height:6),
            Button(onPressed:busy?null:chooseTarget,child:Text('Выбрать games/${current!['game']}')),
            Text(target??'Не выбрана',maxLines:3,overflow:TextOverflow.ellipsis),
            const SizedBox(height:12),
            const Text('Локальные файлы от автора',style:TextStyle(fontWeight:FontWeight.w600)),
            Wrap(spacing:8,runSpacing:8,children:[
              Button(onPressed:busy?null:()=>chooseSource(false),child:const Text('Импорт ZIP')),
              Button(onPressed:busy?null:()=>chooseSource(true),child:const Text('Импорт папки')),
            ]),
            Text(source??'Не выбраны',maxLines:3,overflow:TextOverflow.ellipsis),
            const SizedBox(height:8),
            const Text('Один активный мод на папку игры. Общие файлы пака и внешние исполняемые программы не заменяются.'),
            if (plan != null) ...[
              const SizedBox(height:12),
              Text('Предпросмотр: заменить ${plan!['replace']} · добавить ${plan!['add']} · ${((plan!['bytes'] as num)/1048576).toStringAsFixed(1)} МБ'),
              Text('SHA-256 плана: ${plan!['plan']}'),
              ...((plan!['paths'] as List).take(12).map((p)=>Text('• $p'))),
              if ((plan!['files'] as num)>12) const Text('… и другие файлы'),
            ],
          ],
        ])),
        const SizedBox(height:12),
        if (busy) const ProgressBar(),
        Text(message,maxLines:4,overflow:TextOverflow.ellipsis),
        if (managed) Wrap(spacing:8,runSpacing:8,children:[
          Button(onPressed:busy||target==null?null:refresh,child:const Text('Проверить состояние')),
          Button(onPressed:busy||!canInstall?null:preview,child:const Text('Предпросмотр')),
          FilledButton(onPressed:busy||!canInstall||plan==null?null:()=>change(false),child:const Text('Установить')),
          Button(onPressed:busy||!canRestore?null:()=>change(true),child:const Text('Восстановить')),
        ]),
      ])),
      actions:[Button(onPressed:busy?null:()=>Navigator.pop(context),child:const Text('Закрыть'))],
    );
  }
}
