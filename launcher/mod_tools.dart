// SPDX-License-Identifier: GPL-3.0-only
// Local game-data transactions only; no downloads or external installers.
import 'dart:convert';
import 'dart:io';
import 'package:fluent_ui/fluent_ui.dart';
import 'package:file_picker/file_picker.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:url_launcher/url_launcher.dart';
import 'server_tools.dart';

class ModTools extends StatefulWidget {
  const ModTools({super.key,this.runner});
  final Future<dynamic> Function(List<String>)? runner;
  @override
  State<ModTools> createState() => _ModToolsState();
}

class _ModToolsState extends State<ModTools> {
  List<Map<String,dynamic>> catalog = [];
  Map<String,dynamic>? mod, installed, plan;
  String? target, source;
  String query = '', filter = 'all';
  bool busy = true;
  String message = 'Загружаем каталог…';
  late SharedPreferences prefs;
  String get modId => mod?['id']?.toString() ?? '';
  bool get managed => mod?['managed'] == true;
  List<String> paths(Map<String,dynamic> item) => (item['targets'] as List? ?? []).cast<String>();
  List<Map<String,dynamic>> installs(Map<String,dynamic> item) =>
    (item['installations'] as List? ?? []).map((e)=>Map<String,dynamic>.from(e as Map)).toList();
  bool get canInstall => managed && target != null && source != null && installed?['status'] == 'not_managed';
  bool get canRestore => managed && target != null && installed?['mod'] == modId &&
      ['installed','pending','disabled'].contains(installed?['status']);

  Future<dynamic> call(List<String> args) async {
    if(widget.runner!=null)return widget.runner!(args);
    if (!File(ServerBridge.cli).existsSync()) throw StateError('Не найден встроенный jackboxctl');
    final result = await Process.run(ServerBridge.cli, ['mods', ...args],
        stdoutEncoding: utf8, stderrEncoding: utf8, runInShell: false);
    if (result.exitCode != 0) throw StateError(result.stderr.toString().trim());
    return jsonDecode(result.stdout as String);
  }
  @override
  void initState() {super.initState();load();}
  Future<void> readCatalog() async {
    final rows = (await call(['catalog']) as List).map((e) => Map<String,dynamic>.from(e as Map)).toList();
    if (!mounted) return;
    setState(() {
      catalog = rows;
      if (mod != null) {
        final index = rows.indexWhere((e)=>e['id']==modId);
        if(index>=0)mod=rows[index];
      }
    });
  }
  Future<void> load() async {
    setState((){busy=true;message='Ищем установленные игры…';});
    try {
      prefs=await SharedPreferences.getInstance();
      await readCatalog();
      if (!mounted) return;
      if(catalog.isEmpty){setState(()=>message='Каталог пуст.');return;}
      final id=prefs.getString('mods_last');
      await select(catalog.firstWhere((e)=>e['id']==id,orElse:()=>catalog.first));
    } catch (e) {if(mounted)setState(()=>message='Не удалось загрузить каталог: $e');}
    finally {if(mounted)setState(()=>busy=false);}
  }
  Future<void> select(Map<String,dynamic> item) async {
    final available=paths(item);
    final saved=prefs.getString('mods_target_${item['id']}');
    String? selected;
    if(saved!=null&&Directory(saved).existsSync())selected=saved;
    else if(available.length==1)selected=available.single;
    else {
      final active=installs(item).where((e)=>e['phase']!='missing').toList();
      if(active.length==1)selected=active.single['target'] as String;
    }
    setState((){
      busy=true;mod=item;target=selected;source=null;plan=null;installed=null;
      message=managed?'Выберите папку игры и локальные файлы.':'Откройте руководство автора.';
    });
    try{await prefs.setString('mods_last',modId);}catch(_){}
    if(!mounted)return;
    if(target!=null)await refresh();else setState(()=>busy=false);
  }
  List<String> get args => [modId,'--target',target!];
  Future<void> refresh() async {
    if (!managed || target==null) return;
    setState((){busy=true;plan=null;installed=null;});
    try {
      final state=Map<String,dynamic>.from(await call(['status',...args]) as Map);
      if(!mounted)return;
      setState((){
        installed=state;
        target=state['target'] as String? ?? target;
        message=switch(state['status']){
          'disabled'=>'Исходные файлы активны. Мод сохранён локально и готов к включению.',
          'installed'=>state['mod']==modId?'Модификация установлена. Резервная копия сохранена.':'В этой папке установлен другой управляемый мод.',
          'pending'=>'Операция прервана. Воспользуйтесь восстановлением.',
          'changed'=>'Файлы изменились извне. Автоматический откат заблокирован.',
          _=>'Готово к импорту. Ручные установки не определяются.',
        };
      });
      await prefs.setString('mods_target_$modId',target!);
    }catch(e){if(mounted)setState(()=>message='Не удалось проверить папку: $e');}
    finally{if(mounted)setState(()=>busy=false);}
  }
  Future<void> chooseTarget() async {
    try{
      final path=await FilePicker.platform.getDirectoryPath(dialogTitle:'Пак, .app или games/${mod!['game']}');
      if(!mounted||path==null)return;
      setState((){target=path;source=null;plan=null;installed=null;});await refresh();
    }catch(e){if(mounted)setState(()=>message='Не удалось выбрать папку: $e');}
  }
  Future<void> chooseSource(bool folder) async {
    try{
      final path=folder?await FilePicker.platform.getDirectoryPath(dialogTitle:'Распакованная папка мода'):
        (await FilePicker.platform.pickFiles(type:FileType.custom,allowedExtensions:['zip'],allowMultiple:false,dialogTitle:'ZIP от автора'))?.files.single.path;
      if(mounted&&path!=null)setState((){source=path;plan=null;message='Проверьте содержимое перед установкой.';});
    }catch(e){if(mounted)setState(()=>message='Не удалось выбрать файлы: $e');}
  }
  Future<void> preview() async {
    if(!canInstall)return;
    setState((){busy=true;plan=null;message='Проверяем содержимое и хеши…';});
    try{
      final data=Map<String,dynamic>.from(await call(['plan',...args,'--source',source!]) as Map);
      if(mounted)setState((){plan=data;message='Предпросмотр готов. Файлы игры не изменены.';});
    }catch(e){if(mounted)setState(()=>message='Проверка не пройдена: $e');}
    finally{if(mounted)setState(()=>busy=false);}
  }
  Future<void> toggleMod(bool enable) async {
    if(target==null || installed?['mod']!=modId)return;
    final yes=await showDialog<bool>(context:context,builder:(ctx)=>ContentDialog(
      title:Text(enable?'Включить мод?':'Вернуть предыдущую версию?'),
      content:const Text('Закройте игру. Файлы будут проверены по хешам; мод и исходная версия сохраняются локально.'),
      actions:[Button(onPressed:()=>Navigator.pop(ctx,false),child:const Text('Отмена')),
        FilledButton(onPressed:()=>Navigator.pop(ctx,true),child:const Text('Переключить'))]));
    if(yes!=true||!mounted)return;
    setState(()=>busy=true);
    try{await call([enable?'enable':'disable',...args]);await refresh();}
    catch(e){if(mounted)setState(()=>message='Не удалось переключить: $e');}
    finally{if(mounted)setState(()=>busy=false);}
  }
  Future<void> change(bool restore) async {
    if(restore?!canRestore:!canInstall||plan==null)return;
    final approved=await showDialog<bool>(context:context,builder:(ctx)=>ContentDialog(
      title:Text(restore?'Восстановить файлы?':'Установить мод?'),
      content:Text(restore?'Закройте игру. Изменённые и добавленные файлы будут возвращены к состоянию перед импортом.':
        'Закройте игру. Убедитесь, что архив получен у автора для этого издания. Игровые моды могут содержать код. Исходные файлы будут сохранены.'),
      actions:[Button(onPressed:()=>Navigator.pop(ctx,false),child:const Text('Отмена')),
        FilledButton(onPressed:()=>Navigator.pop(ctx,true),child:const Text('Игра закрыта · продолжить'))]));
    if(approved!=true||!mounted)return;
    setState((){busy=true;message=restore?'Восстанавливаем…':'Создаём резервную копию и устанавливаем…';});
    try{
      await call(restore?['restore',...args]:['install',...args,'--source',source!,'--plan',plan!['plan'] as String]);
      if(mounted){await readCatalog();await refresh();}
    }catch(e){
      if(mounted){setState(()=>plan=null);try{await readCatalog();await refresh();}catch(_){}
        if(mounted)setState(()=>message='Операция не завершена: $e');}
    }finally{if(mounted)setState(()=>busy=false);}
  }
  Future<void> openPage(String key) async {
    if(mod==null)return;
    try{
      if(!await launchUrl(Uri.parse(mod![key] as String),mode:LaunchMode.externalApplication))
        throw StateError('Не удалось открыть источник.');
    }catch(e){if(mounted)setState(()=>message=e.toString());}
  }
  String localLabel(Map<String,dynamic> row) {
    final active=installs(row);
    if(active.any((e)=>e['phase']=='pending'))return 'Требуется восстановление';
    if(active.any((e)=>e['phase']=='missing'))return 'Папка перемещена';
    if(active.isNotEmpty)return 'Есть резервная копия';
    if(paths(row).isNotEmpty)return 'Игра найдена';
    return row['managed']==true?'Локальный импорт':'Руководство';
  }
  Widget section(String title, List<Widget> children) => Padding(
    padding:const EdgeInsets.only(bottom:16),child:Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
      Text(title,style:const TextStyle(fontSize:15,fontWeight:FontWeight.w600)),const SizedBox(height:8),...children]));
  @override
  Widget build(BuildContext context) {
    final current=mod;
    final theme=FluentTheme.of(context),dark=theme.brightness==Brightness.dark;
    final bg=dark?const Color(0xff202f38):const Color(0xffedf3f4);
    final stroke=dark?const Color(0xff40535d):const Color(0xffccd9dc);
    final visible=catalog.where((m){
      final match='${m['title']} ${m['pack']} ${m['author']} ${m['language']}'.toLowerCase().contains(query.toLowerCase().trim());
      return match&&(filter=='all'||filter=='installed'&&installs(m).isNotEmpty||filter=='available'&&paths(m).isNotEmpty);
    }).toList();
    final height=(MediaQuery.of(context).size.height-160).clamp(280.0,620.0).toDouble();
    Widget panel(Widget child)=>Container(decoration:BoxDecoration(color:bg,borderRadius:BorderRadius.circular(10),border:Border.all(color:stroke)),padding:const EdgeInsets.all(14),child:child);
    Widget catalogCard(Map<String,dynamic> row)=>Padding(padding:const EdgeInsets.only(bottom:7),child:Button(
      onPressed:busy?null:()=>select(row),child:Container(width:double.infinity,
        padding:const EdgeInsets.symmetric(vertical:7,horizontal:3),child:Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
          Row(children:[Expanded(child:Text(row['title'].toString(),maxLines:2,overflow:TextOverflow.ellipsis,style:const TextStyle(fontWeight:FontWeight.w600))),
            if(row['id']==modId)const Icon(FluentIcons.check_mark,size:15)]),
          const SizedBox(height:5),Text('${row['pack']} · ${row['language']}',style:const TextStyle(fontSize:12)),
          const SizedBox(height:3),Text(localLabel(row),style:TextStyle(fontSize:12,color:row['id']==modId?theme.accentColor:null))
        ]))));
    Widget details()=>current==null?const Center(child:Text('Выберите модификацию')):ListView(children:[
      Text(current['title'].toString(),style:const TextStyle(fontSize:23,fontWeight:FontWeight.w600)),
      const SizedBox(height:5),Text('${current['pack']} · ${current['author']} · ${current['language']}'),
      const SizedBox(height:12),Text(current['description'].toString()),const SizedBox(height:8),
      Text(current['notes'].toString(),style:const TextStyle(fontSize:13)),
      const SizedBox(height:14),Wrap(spacing:8,runSpacing:8,children:[
        Button(onPressed:busy?null:()=>openPage('source'),child:const Text('Сайт автора')),
        Button(onPressed:busy?null:()=>openPage('guide'),child:const Text('Руководство')),
      ]),const SizedBox(height:18),
      if(managed)...[
        section('Папка игры',[
          if(paths(current).isNotEmpty) Wrap(spacing:6,runSpacing:6,children:paths(current).map((p)=>Button(
            onPressed:busy?null:()async{setState((){target=p;source=null;plan=null;installed=null;});await refresh();},
            child:Text(p==target?'✓ Выбрана':'Папка ${paths(current).indexOf(p)+1}'))).toList()),
          const SizedBox(height:6),Text(target??'Не выбрана',maxLines:3,overflow:TextOverflow.ellipsis),
          const SizedBox(height:8),Wrap(spacing:8,runSpacing:8,children:[
            Button(onPressed:busy?null:chooseTarget,child:const Text('Выбрать вручную')),
            Button(onPressed:busy||target==null?null:refresh,child:const Text('Проверить')),
          ]),
          if(installs(current).any((e)=>e['phase']=='missing'))const Text('Папка с резервной копией перемещена или недоступна. Верните её на прежнее место для отката.'),
        ]),
        if(installed?['status']=='not_managed')section('Файлы модификации',[
          Wrap(spacing:8,runSpacing:8,children:[
            Button(onPressed:busy?null:()=>chooseSource(false),child:const Text('Выбрать ZIP')),
            Button(onPressed:busy?null:()=>chooseSource(true),child:const Text('Выбрать папку')),
          ]),
          const SizedBox(height:6),Text(source??'Файлы не выбраны',maxLines:3,overflow:TextOverflow.ellipsis),
          const SizedBox(height:6),const Text('Только файлы выбранной игры. Общие файлы пака и внешние установщики не заменяются.'),
        ]),
        if(plan!=null)section('Предпросмотр',[
          Text('Заменить: ${plan!['replace']}   Добавить: ${plan!['add']}   ${((plan!['bytes'] as num)/1048576).toStringAsFixed(1)} МБ',
            style:const TextStyle(fontWeight:FontWeight.w600)),
          const SizedBox(height:6),...((plan!['paths'] as List).take(10).map((p)=>Text('• $p'))),
          if((plan!['files'] as num)>10)const Text('… и другие файлы'),
        ]),
        if(installed?['status']=='changed')const Text('Сохраните резервную копию. Автоматическая перезапись файлов после обновления игры не допускается.'),
      ],
    ]);
    return ContentDialog(
      constraints:const BoxConstraints(maxWidth:1120,maxHeight:830),
      title:const Text('Модификации'),
      content:SizedBox(width:980,height:height,child:Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
        Row(children:[
          Expanded(child:TextBox(placeholder:'Поиск по названию, паку или автору',onChanged:(v)=>setState(()=>query=v))),
          const SizedBox(width:8),
          ComboBox<String>(value:filter,items:const [
            ComboBoxItem(value:'all',child:Text('Все моды')),
            ComboBoxItem(value:'installed',child:Text('Мои моды')),
            ComboBoxItem(value:'available',child:Text('Игра найдена')),
          ],onChanged:(v){if(v!=null)setState(()=>filter=v);}),
          const SizedBox(width:8),Button(onPressed:busy?null:load,child:const Text('Обновить')),
        ]),
        const SizedBox(height:12),
        Expanded(child:LayoutBuilder(builder:(context,limits){
          if(limits.maxWidth<680)return Column(children:[
            SizedBox(height:108,child:ListView(scrollDirection:Axis.horizontal,children:visible.map((row)=>SizedBox(width:215,child:Padding(padding:const EdgeInsets.only(right:8),child:catalogCard(row)))).toList())),
            const SizedBox(height:8),Expanded(child:panel(details())),
          ]);
          return Row(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
            SizedBox(width:limits.maxWidth*0.36,child:ListView(children:visible.isEmpty?[const Text('Модификации не найдены')]:visible.map(catalogCard).toList())),
            const SizedBox(width:12),Expanded(child:panel(details())),
          ]);
        })),
        const SizedBox(height:10),if(busy)const ProgressBar(),
        Text(message,maxLines:3,overflow:TextOverflow.ellipsis),
        if(managed)Padding(padding:const EdgeInsets.only(top:8),child:Wrap(spacing:8,runSpacing:6,children:[
          if(installed?['status']=='not_managed')...[
            Button(onPressed:busy||!canInstall?null:preview,child:const Text('Предпросмотр')),
            FilledButton(onPressed:busy||!canInstall||plan==null?null:()=>change(false),child:const Text('Установить')),
          ],
          if(installed?['mod']==modId && installed?['status']=='installed')
            FilledButton(onPressed:busy?null:()=>toggleMod(false),child:const Text('Отключить мод')),
          if(installed?['mod']==modId && installed?['status']=='disabled')
            FilledButton(onPressed:busy?null:()=>toggleMod(true),child:const Text('Включить мод')),
          if(canRestore)Button(onPressed:busy?null:()=>change(true),child:const Text('Восстановить исходные файлы')),
        ])),
      ])),
      actions:[Button(onPressed:busy?null:()=>Navigator.pop(context),child:const Text('Закрыть'))],
    );
  }
}
