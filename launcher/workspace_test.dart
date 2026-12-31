// SPDX-License-Identifier: GPL-3.0-only
// No network, actual games, filesystem changes or native processes.
import 'dart:convert';
import 'dart:io';
import 'package:fluent_ui/fluent_ui.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:jackbox_patcher/jackbox_client/mod_tools.dart';
import 'package:jackbox_patcher/jackbox_client/server_tools.dart';
import 'package:jackbox_patcher/jackbox_client/update_tools.dart';

void main() {
  setUp(() => SharedPreferences.setMockInitialValues({}));

  Future<void> mount(WidgetTester tester, Widget content) async {
    tester.view.physicalSize = const Size(1280, 900);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    await tester.pumpWidget(FluentApp(home: NavigationView(content: Center(child: content))));
    await tester.pumpAndSettle();
  }

  testWidgets('mod catalogue search and local import controls', (tester) async {
    Map<String, dynamic> item(String id, String title) => {
      'id': id,
      'title': title,
      'pack': 'Party Pack 6',
      'language': 'RU',
      'author': 'Fixture',
      'description': 'Synthetic description',
      'notes': 'Fixture notes',
      'managed': true,
      'game': 'TriviaDeath2',
      'targets': <String>[],
      'installations': <dynamic>[],
    };
    await mount(
      tester,
      ModTools(
        runner: (args) async {
          expect(args, ['catalog']);
          return [item('first', 'Test Mod One'), item('second', 'Test Mod Two')];
        },
      ),
    );
    expect(find.text('Test Mod Two'), findsOneWidget);
    expect(find.text('Выбрать вручную'), findsOneWidget);
    await tester.enterText(find.byType(TextBox), 'Two');
    await tester.pumpAndSettle();
    expect(find.text('Test Mod Two'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('diagnostics shows 1-click best server, best controller and top lists', (tester) async {
    final calls = <List<String>>[];
    await mount(
      tester,
      ServerTools(
        runner: (args) async {
          calls.add(args);
          if (args.first == 'packs') return ProcessResult(1, 0, '[]', '');
          if (args.first == 'steam-status') return ProcessResult(1, 0, '{"total":0,"configured":0,"games":[]}', '');
          expect(args.first, 'test');
          return ProcessResult(
            1,
            0,
            jsonEncode({
              'backend': 'klucva',
              'reason': 'API отвечает',
              'controllers': ['WI', 'RU'],
              'best_server': {
                'rank': 1,
                'id': 'klucva',
                'label': 'Клюква',
                'host': 'jb-ecast.klucva.ru',
                'p50': 62,
                'good': 3,
                'n': 3,
                'api_verified': true,
                'available': true,
                'status': 'API стабилен',
              },
              'best_controller': {
                'rank': 1,
                'id': 'WI',
                'label': 'What If?',
                'host': 'jackbox.fun',
                'p50': 95,
                'good': 3,
                'n': 3,
                'available': true,
                'compatible': true,
                'status': 'Стабильно',
              },
              'ranked_servers': [
                {
                  'rank': 1,
                  'id': 'klucva',
                  'label': 'Клюква',
                  'host': 'jb-ecast.klucva.ru',
                  'p50': 62,
                  'good': 3,
                  'n': 3,
                  'api_verified': true,
                  'available': true,
                  'official': false,
                  'status': 'API стабилен',
                },
              ],
              'ranked_controllers': [
                {
                  'rank': 1,
                  'id': 'WI',
                  'label': 'What If?',
                  'host': 'jackbox.fun',
                  'p50': 95,
                  'good': 3,
                  'n': 3,
                  'available': true,
                  'compatible': true,
                  'official': false,
                  'status': 'Стабильно',
                },
              ],
              'rows': [],
            }),
            '',
          );
        },
      ),
    );
    expect(calls.where((a) => a.first == 'test'), isEmpty);
    await tester.tap(find.text('Проверить серверы и контроллеры'));
    await tester.pumpAndSettle();
    expect(find.text('ЛУЧШИЙ СЕРВЕР'), findsOneWidget);
    expect(find.text('ЛУЧШИЙ КОНТРОЛЛЕР'), findsOneWidget);
    expect(find.text('Топ игровых серверов'), findsOneWidget);
    expect(find.text('Топ контроллеров'), findsOneWidget);
    expect(find.text('Клюква'), findsWidgets);
    expect(find.text('What If?'), findsWidgets);
    expect(tester.takeException(), isNull);
  });

  testWidgets('updater dialog shows signed update state without network', (tester) async {
    await mount(
      tester,
      UpdateTools(
        appDirOverride: '/tmp/fake-launcher',
        runner: (args) async {
          expect(args.first, 'update');
          return ProcessResult(
            1,
            0,
            jsonEncode({
              'current_version': '0.5.0',
              'latest_version': '0.6.0',
              'update_available': true,
              'signed_bundle': true,
              'html_url': 'https://github.com/Basil-AS/jackbox_client/releases/tag/v0.6.0',
              'notes': 'Новая версия 0.6.0',
            }),
            '',
          );
        },
      ),
    );
    expect(find.text('Доступна новая версия 0.6.0.'), findsOneWidget);
    expect(find.text('Скачать, проверить и обновить'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
}
