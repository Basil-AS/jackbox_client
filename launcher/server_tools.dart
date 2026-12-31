// SPDX-License-Identifier: GPL-3.0-only
// Original extension for Jackbox Utility. No telemetry or shell command interpolation.
import 'dart:convert';
import 'dart:io';
import 'package:fluent_ui/fluent_ui.dart';
import 'package:flutter/services.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:url_launcher/url_launcher.dart';

class ServerBridge {
  static const hosts = <String, String>{
    'klucva': 'jb-ecast.klucva.ru',
    'rujackbox': 'server.rujackbox.loamfy.com',
    'klucva-port': 'jb-ecast.klucva.ru:38203',
  };
  static const controllerHosts = <String,String>{
    'What If?':'jackbox.fun','Jackbox.RU':'jackbox.ru','The Box':'jackbox.su',
    'Translate Guardians':'jack.trgu.ru','Jackbox Games':'jackbox.tv',
  };
  static const labels = <String, String>{
    'default': 'Без переопределения', 'auto':'Автоматически · лучший API', 'klucva': 'Клюква · 443',
    'rujackbox': 'RuJackbox', 'klucva-port': 'Клюква · альтернативный порт',
  };
  static String get cli {
    final directory = File(Platform.resolvedExecutable).parent.path;
    return '$directory${Platform.pathSeparator}jackboxctl${Platform.isWindows ? '.exe' : ''}';
  }
  static Future<ProcessResult> run(List<String> args) {
    if (!File(cli).existsSync()) throw StateError('Не найден встроенный jackboxctl');
    return Process.run(cli,args,stdoutEncoding:utf8,stderrEncoding:utf8,runInShell:false)
      .timeout(const Duration(seconds:90));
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
    final prefs=await SharedPreferences.getInstance();
    final value=prefs.getString('jackbox_client_controller') ?? 'What If?';
    return controllerHosts.containsKey(value)?value:'What If?';
  }
  static Future<void> setController(String value) async {
    if(!controllerHosts.containsKey(value))return;
    await (await SharedPreferences.getInstance()).setString('jackbox_client_controller',value);
  }
  static Future<String?> get launchHost async {
    final selected=await mode;
    if(selected!='auto')return hosts[selected];
    final result=await run(['test','--json','--samples','2','--timeout','2','--backends-only']);
    if(result.exitCode!=0)throw StateError('Не удалось проверить backend');
    final report=jsonDecode(result.stdout as String) as Map<String,dynamic>;
    final best=hosts[report['backend']];
    if(best==null)throw StateError('Нет доступного API; запуск отменён');
    return best;
  }
}

class ServerTools extends StatefulWidget {
  const ServerTools({super.key,this.runner});
  final Future<ProcessResult> Function(List<String>)? runner;
  @override
  State<ServerTools> createState() => _ServerToolsState();
}
class _ServerToolsState extends State<ServerTools> {
  static const roomBackends=<String,String>{
    'klucva':'Клюква','rujackbox':'RuJackbox','klucva-port':'Клюква :38203',
    'official':'Официальный Ecast','official-legacy':'Официальный Blobcast',
  };
  static const origins=<String,String>{'What If?':'WI','Jackbox.RU':'RU','The Box':'The Box',
    'Translate Guardians':'TrGu','Jackbox Games':'Official'};
  static const groups=<String,String>{'all':'Все','backend':'Серверы','controller':'Контроллеры','catalog':'Каталоги'};
  String controller='What If?', mode='default', status='Проверка ещё не запускалась.', filter='all';
  String? recommended, checkedAt;
  List<String> controllers=[];
  List<dynamic> rows=[];
  List<Map<String,dynamic>> packs=[];
  int selectedPack=0;
  bool busy=false, deep=false, onlyProblems=false, details=false;
  @override
  void initState() {super.initState();init();}
  Future<ProcessResult> run(List<String> args)=>widget.runner?.call(args)??ServerBridge.run(args);
  Future<void> init() async {
    final savedMode=await ServerBridge.mode,savedController=await ServerBridge.controller;
    if(mounted)setState((){mode=savedMode;controller=savedController;});
    try{
      final r=await run(['packs']);
      if(r.exitCode==0&&mounted)setState(()=>packs=(jsonDecode(r.stdout as String) as List)
          .map((e)=>Map<String,dynamic>.from(e as Map)).toList());
    }catch(_){}
  }
  Future<void> scan() async {
    setState((){busy=true;status='Проверяем серверы и контроллеры…';recommended=null;rows=[];checkedAt=null;});
    try{
      final result=await run(['test','--json','--samples',deep?'5':'3']);
      if(result.exitCode!=0)throw StateError(result.stderr.toString());
      final parsed=jsonDecode(result.stdout as String) as Map<String,dynamic>;
      if(mounted)setState((){
        rows=(parsed['rows'] as List<dynamic>);recommended=parsed['backend'] as String?;
        controllers=(parsed['controllers'] as List<dynamic>).map((v)=>v.toString()).toList();
        status=parsed['reason'].toString();
        final now=DateTime.now();checkedAt='${now.hour.toString().padLeft(2,'0')}:${now.minute.toString().padLeft(2,'0')}';
      });
    }catch(error){if(mounted)setState(()=>status='Ошибка диагностики: $error');}
    finally{if(mounted)setState(()=>busy=false);}
  }
  Future<void> selectMode(String value) async {
    await ServerBridge.setMode(value);if(mounted)setState(()=>mode=value);
  }
  Future<void> selectController(String value) async {
    await ServerBridge.setController(value);if(mounted)setState(()=>controller=value);
  }
  Future<void> applySteam(bool restore) async {
    setState((){busy=true;status='Готовим предварительный просмотр…';});
    final args=<String>[...(restore?['restore']:['set',mode=='default'?'official':mode]),
      if(selectedPack!=0)...['--pack',selectedPack.toString()]];
    try{
      final preview=await run([...args,'--dry-run']);
      if(preview.exitCode!=0)throw StateError(preview.stderr.toString());
      if(!mounted)return;
      final confirmed=await showDialog<bool>(context:context,builder:(ctx)=>ContentDialog(
        title:Text(restore?'Откат параметров Steam':'Изменить параметры Steam'),
        content:SizedBox(width:560,height:250,child:SingleChildScrollView(child:Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
          const Text('Закройте Steam перед применением.'),const SizedBox(height:8),Text(preview.stdout.toString()),
        ]))),
        actions:[Button(child:const Text('Отмена'),onPressed:()=>Navigator.pop(ctx,false)),
          FilledButton(child:const Text('Steam закрыт · применить'),onPressed:()=>Navigator.pop(ctx,true))]));
      if(confirmed==true){
        final result=await run(args);
        if(result.exitCode!=0)throw StateError(result.stderr.toString());
        await ServerBridge.setMode('default');
        if(mounted)setState((){mode='default';status='Готово. '+result.stdout.toString();});
      }else if(mounted)setState(()=>status='Отменено; настройки не изменены.');
    }catch(error){if(mounted)setState(()=>status='Ошибка: $error');}
    finally{if(mounted)setState(()=>busy=false);}
  }
  Future<void> checkRoom() async {
    final code=TextEditingController();String room=roomBackends.containsKey(mode)?mode:(recommended??'klucva');
    final selection=await showDialog<List<String>>(context:context,builder:(ctx)=>StatefulBuilder(builder:(ctx,localSet)=>ContentDialog(
      title:const Text('Проверить свою комнату'),
      content:Column(mainAxisSize:MainAxisSize.min,crossAxisAlignment:CrossAxisAlignment.start,children:[
        const Text('Код с экрана игры'),const SizedBox(height:6),
        TextBox(controller:code,placeholder:'ABCD',maxLength:4,inputFormatters:[FilteringTextInputFormatter.allow(RegExp('[A-Za-z]'))],
          onChanged:(_)=>localSet((){})),
        const SizedBox(height:12),ComboBox<String>(value:room,items:roomBackends.entries.map((e)=>ComboBoxItem(value:e.key,child:Text(e.value))).toList(),
          onChanged:(v){if(v!=null)localSet(()=>room=v);}),
        const SizedBox(height:8),Text('Один API-запрос на выбранный сервер с Origin ${ServerBridge.controllerHosts[controller]}. Код не отправляется другим серверам.'),
      ]),actions:[Button(onPressed:()=>Navigator.pop(ctx),child:const Text('Отмена')),
        FilledButton(onPressed:RegExp(r'^[A-Za-z]{4}$').hasMatch(code.text)?()=>Navigator.pop(ctx,[room,code.text.toUpperCase()]):null,child:const Text('Проверить'))])));
    code.dispose();
    if(selection==null||!mounted)return;
    setState((){busy=true;status='Проверяем комнату…';});
    try{
      final result=await run(['room',selection[1],'--backend',selection[0],'--controller',origins[controller]??'WI']);
      if(result.exitCode!=0)throw StateError(result.stderr.toString());
      if(mounted)setState(()=>status=result.stdout.toString().trim());
    }catch(e){if(mounted)setState(()=>status='Ошибка проверки комнаты: $e');}
    finally{if(mounted)setState(()=>busy=false);}
  }
  String metric(dynamic value)=>value is num?value.toStringAsFixed(0):'—';
  String get report=>['Jackbox Client · ${checkedAt??""}',for(final raw in rows)
      '${raw['host']} ${raw['path']} ${raw['good']}/${raw['n']} p50=${metric(raw['median'])} p95=${metric(raw['p95'])} ms HTTP ${raw['codes']}',
      'Сетевые пробы, не тест игры.'].join('\n');
  Future<void> openController() async {
    try{if(!await launchUrl(Uri.https(ServerBridge.controllerHosts[controller]!,'/'),mode:LaunchMode.externalApplication))
      throw StateError('Не удалось открыть браузер');}
    catch(e){if(mounted)setState(()=>status=e.toString());}
  }
  @override
  Widget build(BuildContext context) {
    final theme=FluentTheme.of(context),dark=theme.brightness==Brightness.dark;
    final background=dark?const Color(0xff202f38):const Color(0xffeef4f3);
    final border=dark?const Color(0xff40535d):const Color(0xffccd9dc);
    Widget panel(Widget child)=>Container(decoration:BoxDecoration(color:background,borderRadius:BorderRadius.circular(10),border:Border.all(color:border)),padding:const EdgeInsets.all(14),child:child);
    Widget heading(String text)=>Text(text,style:const TextStyle(fontWeight:FontWeight.w600,fontSize:17));
    final visible=rows.where((r)=>(filter=='all'||r['group']==filter)&&(!onlyProblems||r['good']!=r['n'])).toList();
    final count=rows.where((r)=>r['good']==r['n']).length;
    final height=(MediaQuery.of(context).size.height-160).clamp(300.0,620.0).toDouble();
    Widget settings()=>ListView(children:[
      heading('Сервер запуска'),const SizedBox(height:10),
      ComboBox<String>(isExpanded:true,value:mode,items:ServerBridge.labels.entries.map((e)=>ComboBoxItem(value:e.key,child:Text(e.value))).toList(),
        onChanged:busy?null:(v){if(v!=null)selectMode(v);}),
      const SizedBox(height:7),const Text('Применяется при запуске игры из лаунчера.'),
      if(recommended!=null)...[
        const SizedBox(height:8),FilledButton(onPressed:busy?null:()=>selectMode(recommended!),child:const Text('Использовать рекомендацию')),
        const SizedBox(height:6),Button(onPressed:()async{
          await Clipboard.setData(ClipboardData(text:'-jbg.config serverUrl=${ServerBridge.hosts[recommended]}'));
          if(mounted)setState(()=>status='Параметр Steam скопирован.');
        },child:const Text('Скопировать параметр Steam')),
      ],
      const SizedBox(height:18),heading('Контроллер'),const SizedBox(height:8),
      ComboBox<String>(isExpanded:true,value:controller,items:ServerBridge.controllerHosts.keys.map((e)=>ComboBoxItem(value:e,child:Text(e))).toList(),
          onChanged:busy?null:(v){if(v!=null)selectController(v);}),
      const SizedBox(height:6),Text(ServerBridge.controllerHosts[controller]!),
      const SizedBox(height:8),Button(onPressed:openController,child:const Text('Открыть контроллер')),
      const SizedBox(height:6),Button(onPressed:busy?null:checkRoom,child:const Text('Проверить свою комнату')),
      const SizedBox(height:18),heading('Steam вне лаунчера'),const SizedBox(height:8),
      ComboBox<int>(isExpanded:true,value:selectedPack,items:[
        const ComboBoxItem(value:0,child:Text('Все установленные паки')),
        ...packs.map((p)=>ComboBoxItem(value:p['number'] as int,child:Text('Party Pack ${p['number']}'))),
      ],onChanged:busy?null:(v){if(v!=null)setState(()=>selectedPack=v);}),
      const SizedBox(height:8),Button(onPressed:busy?null:()=>applySteam(false),child:const Text('Настроить Steam…')),
      const SizedBox(height:6),Button(onPressed:busy?null:()=>applySteam(true),child:const Text('Восстановить параметры…')),
      const SizedBox(height:6),const Text('Не используйте два переопределения одновременно.'),
    ]);
    Widget results()=>Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
      heading(rows.isEmpty?'Диагностика':'$count из ${rows.length} проб стабильны'),
      const SizedBox(height:7),
      if(recommended!=null)Text('Рекомендация: ${ServerBridge.labels[recommended]} · ${controllers.isEmpty?'контроллеры не подтверждены':controllers.join(', ')}',
        style:const TextStyle(fontWeight:FontWeight.w600)),
      if(checkedAt!=null)Text('Замер в $checkedAt · при смене сети повторите проверку'),
      const SizedBox(height:8),
      Wrap(spacing:8,runSpacing:8,crossAxisAlignment:WrapCrossAlignment.center,children:[
        FilledButton(onPressed:busy?null:scan,child:Text(rows.isEmpty?'Проверить всё':'Повторить')),
        Checkbox(checked:deep,onChanged:busy?null:(v)=>setState(()=>deep=v??false),content:const Text('5 замеров')),
        ComboBox<String>(value:filter,items:groups.entries.map((e)=>ComboBoxItem(value:e.key,child:Text(e.value))).toList(),
          onChanged:(v){if(v!=null)setState(()=>filter=v);}),
        Checkbox(checked:onlyProblems,onChanged:(v)=>setState(()=>onlyProblems=v??false),content:const Text('Проблемы')),
        Checkbox(checked:details,onChanged:(v)=>setState(()=>details=v??false),content:const Text('Детали')),
      ]),
      const SizedBox(height:10),
      Expanded(child:rows.isEmpty?Center(child:Text(busy?'Идёт диагностика…':'Проверьте HTTPS и игровые API перед запуском.')):
        visible.isEmpty?const Center(child:Text('Ничего не найдено')):ListView.builder(itemCount:visible.length,itemBuilder:(context,index){
        final r=visible[index],ok=r['good']==r['n'];
        final color=ok?(dark?const Color(0xff80dcb6):const Color(0xff146d50)):
          (dark?const Color(0xffffb57b):const Color(0xff9a4a0b));
        return Padding(padding:const EdgeInsets.only(bottom:7),child:panel(Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
          Row(children:[Expanded(child:Text(r['host'].toString(),style:const TextStyle(fontWeight:FontWeight.w600),overflow:TextOverflow.ellipsis)),
            Text('${r['good']}/${r['n']}',style:TextStyle(color:color,fontWeight:FontWeight.w600))]),
          const SizedBox(height:4),Text('${r['path']=='/'?'HTTPS':r['path'].toString().startsWith('/room')?'Blobcast':'Ecast'}   ·   p50 ${metric(r['median'])} мс   p95 ${metric(r['p95'])} мс'),
          if(details)...[const SizedBox(height:4),Text('DNS ${metric(r['dns'])} · TCP ${metric(r['tcp'])} · TLS ${metric(r['tls'])} мс'),
            Text('HTTP ${r['codes']} · IP ${r['ip']??'—'}')],
        ])));
      })),
      const SizedBox(height:8),const Text('p50/p95 — HTTP TTFB, не игровой RTT.',style:TextStyle(fontSize:12)),
    ]);
    return ContentDialog(
      constraints:const BoxConstraints(maxWidth:1120,maxHeight:830),title:const Text('Подключение и диагностика'),
      content:SizedBox(width:990,height:height,child:Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
        Expanded(child:LayoutBuilder(builder:(context,limits){
          if(limits.maxWidth<680)return Column(children:[
            SizedBox(height:170,child:panel(settings())),const SizedBox(height:10),Expanded(child:results()),
          ]);
          return Row(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
            SizedBox(width:limits.maxWidth*0.34,child:panel(settings())),const SizedBox(width:14),Expanded(child:results()),
          ]);
        })),
        const SizedBox(height:8),if(busy)const ProgressBar(),
        Text(status,maxLines:5,overflow:TextOverflow.ellipsis),
      ])),
      actions:[Button(onPressed:rows.isEmpty?null:()async{
        await Clipboard.setData(ClipboardData(text:report));if(mounted)setState(()=>status='Отчёт скопирован.');
      },child:const Text('Скопировать отчёт')),Button(onPressed:busy?null:()=>Navigator.pop(context),child:const Text('Закрыть'))],
    );
  }
}
