// SPDX-License-Identifier: GPL-3.0-only
// Original extension for Jackbox Utility. No telemetry or shell command interpolation.
import 'dart:convert';
import 'dart:io';
import 'package:fluent_ui/fluent_ui.dart';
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
  static Future<String?> get launchHost async {
    final selected=await mode;
    if(selected!='auto')return hosts[selected];
    final result=await run(['test','--json','--samples','2','--timeout','2']);
    if(result.exitCode!=0)throw StateError('Не удалось проверить backend');
    final report=jsonDecode(result.stdout as String) as Map<String,dynamic>;
    final best=hosts[report['backend']];
    if(best==null)throw StateError('Нет доступного API; запуск отменён');
    return best;
  }
}

class ServerTools extends StatefulWidget {
  const ServerTools({super.key});
  @override
  State<ServerTools> createState() => _ServerToolsState();
}
class _ServerToolsState extends State<ServerTools> {
  String controller='What If?', mode='default', status='Проверка ещё не запускалась.';
  String? recommended;
  List<String> controllers=[];
  List<dynamic> rows=[];
  bool busy=false;
  @override
  void initState() {
    super.initState();
    ServerBridge.mode.then((value){if(mounted)setState(()=>mode=value);});
  }
  Future<void> scan() async {
    setState((){busy=true;status='Проверяем серверы и контроллеры…';});
    try{
      final result=await ServerBridge.run(['test','--json']);
      if(result.exitCode!=0)throw StateError(result.stderr.toString());
      final parsed=jsonDecode(result.stdout as String) as Map<String,dynamic>;
      if(mounted)setState((){
        rows=(parsed['rows'] as List<dynamic>);recommended=parsed['backend'] as String?;
        controllers=(parsed['controllers'] as List<dynamic>).map((v)=>v.toString()).toList();
        status=parsed['reason'].toString();
      });
    }catch(error){if(mounted)setState(()=>status='Ошибка диагностики: $error');}
    finally{if(mounted)setState(()=>busy=false);}
  }
  Future<void> applySteam(bool restore) async {
    setState((){busy=true;status='Готовим предварительный просмотр…';});
    final args=restore?['restore']:['set',mode=='default'?'official':mode];
    try{
      final preview=await ServerBridge.run([...args,'--dry-run']);
      if(preview.exitCode!=0)throw StateError(preview.stderr.toString());
      if(!mounted)return;
      final confirmed=await showDialog<bool>(context:context,builder:(ctx)=>ContentDialog(
        title:Text(restore?'Откат параметров Steam':'Изменить параметры Steam'),
        content:SizedBox(width:560,height:280,child:SingleChildScrollView(child:SelectableText(preview.stdout.toString()))),
        actions:[Button(child:const Text('Отмена'),onPressed:()=>Navigator.pop(ctx,false)),
          FilledButton(child:const Text('Применить'),onPressed:()=>Navigator.pop(ctx,true))]));
      if(confirmed==true){
        final result=await ServerBridge.run(args);
        if(result.exitCode!=0)throw StateError(result.stderr.toString());
        await ServerBridge.setMode('default');
        if(mounted)setState((){mode='default';status='Готово. '+result.stdout.toString();});
      }else if(mounted)setState(()=>status='Отменено; настройки не изменены.');
    }catch(error){if(mounted)setState(()=>status='Ошибка: $error');}
    finally{if(mounted)setState(()=>busy=false);}
  }
  String metric(dynamic value)=>value is num?value.toStringAsFixed(0):'—';
  @override
  Widget build(BuildContext context) {
    return ContentDialog(
      constraints:const BoxConstraints(maxWidth:950,maxHeight:680),
      title:const Text('Серверы и контроллеры'),
      content:SizedBox(width:820,height:520,child:Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
        Wrap(spacing:8,runSpacing:8,crossAxisAlignment:WrapCrossAlignment.center,children:[
          FilledButton(onPressed:busy?null:scan,child:const Text('Проверить все')),
          ComboBox<String>(value:mode,items:ServerBridge.labels.entries.map((entry)=>
            ComboBoxItem(value:entry.key,child:Text(entry.value))).toList(),
            onChanged:busy?null:(value)async{if(value==null)return;await ServerBridge.setMode(value);if(mounted)setState(()=>mode=value);}),
          Button(onPressed:busy||recommended==null?null:()async{
            await ServerBridge.setMode(recommended!);if(mounted)setState(()=>mode=recommended!);
          },child:const Text('Выбрать лучший')),
        ]),
        const SizedBox(height:8),
        const Text('Выбор применяется при следующем запуске Steam/native-игры из лаунчера. Для запуска вне лаунчера можно изменить параметры Steam отдельно. Не используйте оба переопределения одновременно.'),
        const SizedBox(height:8),
        Wrap(spacing:8,crossAxisAlignment:WrapCrossAlignment.center,children:[
          ComboBox<String>(value:controller,items:ServerBridge.controllerHosts.keys.map((name)=>
            ComboBoxItem(value:name,child:Text(name))).toList(),
            onChanged:(value){if(value!=null)setState(()=>controller=value);}),
          Button(onPressed:()async{
            await launchUrl(Uri.https(ServerBridge.controllerHosts[controller]!,''),mode:LaunchMode.externalApplication);
          },child:const Text('Открыть контроллер')),
        ]),
        const SizedBox(height:8),
        Wrap(spacing:8,children:[
          Button(onPressed:busy?null:()=>applySteam(false),child:const Text('Применить к Steam…')),
          Button(onPressed:busy?null:()=>applySteam(true),child:const Text('Восстановить Steam…')),
        ]),
        const SizedBox(height:12),
        if(busy)const ProgressBar(),
        Text(status,maxLines:4,overflow:TextOverflow.ellipsis),
        if(recommended!=null)Text('Рекомендация: ${ServerBridge.labels[recommended] ?? recommended} · контроллеры: ${controllers.isEmpty?'не подтверждены':controllers.join(', ')}'),
        const SizedBox(height:8),
        Expanded(child:ListView.builder(itemCount:rows.length,itemBuilder:(context,index){
          final row=rows[index] as Map<String,dynamic>;
          return Container(padding:const EdgeInsets.symmetric(vertical:6),child:Row(children:[
            Expanded(flex:3,child:Text('${row['name']} · ${row['host']}')),
            Expanded(flex:2,child:Text(row['path']=='/'?'HTTPS':row['path'].toString())),
            Expanded(child:Text('${row['good']}/${row['n']}')),
            Expanded(child:Text('p50 ${metric(row['median'])}')),
            Expanded(child:Text('p95 ${metric(row['p95'])}')),
          ]));
        })),
        const Text('p50/p95 — HTTP TTFB, не игровой RTT. Результат не подтверждает активную игровую сессию.'),
      ])),
      actions:[Button(onPressed:busy?null:()=>Navigator.pop(context),child:const Text('Закрыть'))],
    );
  }
}
