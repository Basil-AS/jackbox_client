// SPDX-License-Identifier: GPL-3.0-only
// No network, actual games, filesystem changes or native processes.
import 'dart:convert';
import 'dart:io';
import 'package:fluent_ui/fluent_ui.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:jackbox_patcher/jackbox_client/mod_tools.dart';
import 'package:jackbox_patcher/jackbox_client/server_tools.dart';

void main() {
  setUp(()=>SharedPreferences.setMockInitialValues({}));
  Future<void> mount(WidgetTester tester, Widget content) async {
    tester.view.physicalSize=const Size(1280,900);
    tester.view.devicePixelRatio=1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    await tester.pumpWidget(FluentApp(home:NavigationView(content:Center(child:content))));
    await tester.pumpAndSettle();
  }
  testWidgets('mod catalogue search and local import controls', (tester) async {
    Map<String,dynamic> item(String id,String title)=>{'id':id,'title':title,'pack':'Party Pack 6',
      'language':'RU','author':'Fixture','description':'Synthetic description','notes':'Fixture notes',
      'managed':true,'game':'TriviaDeath2','targets':<String>[],'installations':<dynamic>[]};
    await mount(tester,ModTools(runner:(args) async{
      expect(args, ['catalog']);return [item('first','Test Mod One'),item('second','Test Mod Two')];
    }));
    expect(find.text('Test Mod Two'),findsOneWidget);
    expect(find.text('Выбрать вручную'),findsOneWidget);
    await tester.enterText(find.byType(TextBox),'Two');
    await tester.pumpAndSettle();
    expect(find.text('Test Mod Two'),findsOneWidget);
    expect(tester.takeException(),isNull);
  });
  testWidgets('diagnostics renders an explicit scan and result without network', (tester) async {
    final calls=<List<String>>[];
    await mount(tester,ServerTools(runner:(args) async {
      calls.add(args);
      if(args.first=='packs')return ProcessResult(1,0,'[]','');
      expect(args.first,'test');
      return ProcessResult(1,0,jsonEncode({'backend':'klucva','reason':'API отвечает','controllers':['WI'],
        'rows':[{'host':'example.invalid','path':'/','group':'backend','good':3,'n':3,'median':100,'p95':120}]}),'');
    }));
    expect(calls.where((a)=>a.first=='test'),isEmpty);
    await tester.tap(find.text('Проверить всё'));await tester.pumpAndSettle();
    expect(find.text('example.invalid'),findsOneWidget);
    expect(find.text('1 из 1 проб стабильны'),findsOneWidget);
    expect(tester.takeException(),isNull);
  });
}
