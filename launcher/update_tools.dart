// SPDX-License-Identifier: GPL-3.0-only
import 'dart:convert';
import 'dart:io';
import 'package:fluent_ui/fluent_ui.dart';
import 'package:jackbox_patcher/jackbox_client/server_tools.dart';
import 'package:url_launcher/url_launcher.dart';

class UpdateTools extends StatefulWidget {
  const UpdateTools({super.key, this.runner, this.appDirOverride, this.onRelaunch});
  final Future<ProcessResult> Function(List<String>)? runner;
  final String? appDirOverride;
  final VoidCallback? onRelaunch;

  @override
  State<UpdateTools> createState() => _UpdateToolsState();
}

class _UpdateToolsState extends State<UpdateTools> {
  bool checking = true;
  bool updating = false;
  Map<String, dynamic>? info;
  String status = 'Проверяем актуальную версию на GitHub…';

  @override
  void initState() {
    super.initState();
    check();
  }

  Future<ProcessResult> run(List<String> args) =>
      widget.runner?.call(args) ?? ServerBridge.run(args);

  String? detectAppDir() {
    if (widget.appDirOverride != null) return widget.appDirOverride;
    final exe = File(Platform.resolvedExecutable).absolute;
    if (Platform.isMacOS) {
      Directory dir = exe.parent;
      while (true) {
        if (dir.path.toLowerCase().endsWith('.app')) return dir.path;
        final parent = dir.parent;
        if (parent.path == dir.path) return null;
        dir = parent;
      }
    }
    if (Platform.isWindows) return exe.parent.path;
    return null;
  }

  Future<void> check() async {
    setState(() {
      checking = true;
      status = 'Проверяем подписанные релизы на GitHub…';
    });
    try {
      final result = await run(['update', '--check', '--target', 'launcher', '--json']);
      if (result.exitCode != 0) throw StateError(result.stderr.toString().trim());
      final parsed = jsonDecode(result.stdout as String) as Map<String, dynamic>;
      if (!mounted) return;
      setState(() {
        info = parsed;
        if (parsed['update_available'] == true) {
          status = 'Доступна новая версия ${parsed['latest_version']}.';
        } else {
          status = 'Установлена актуальная версия (${parsed['current_version']}).';
        }
      });
    } catch (error) {
      if (mounted) setState(() => status = 'Не удалось проверить обновления: $error');
    } finally {
      if (mounted) setState(() => checking = false);
    }
  }

  Future<void> apply() async {
    final appDir = detectAppDir();
    if (appDir == null) {
      setState(() => status = 'Не удалось определить папку установленного лаунчера.');
      return;
    }
    setState(() {
      updating = true;
      status = 'Скачиваем релиз и проверяем SHA-256 и подпись GitHub…';
    });
    try {
      final result = await run([
        'update',
        '--apply',
        '--target',
        'launcher',
        '--app-dir',
        appDir,
        '--wait-pid',
        '$pid',
        '--json',
      ]);
      if (result.exitCode != 0) throw StateError(result.stderr.toString().trim());
      final parsed = jsonDecode(result.stdout as String) as Map<String, dynamic>;
      if (!mounted) return;
      setState(() {
        status = parsed['reason']?.toString() ?? 'Обновление проверено, перезапускаем лаунчер…';
      });
      if (parsed['staged_relaunch'] == true) {
        if (widget.onRelaunch != null) {
          widget.onRelaunch!();
        } else {
          await Future.delayed(const Duration(milliseconds: 500));
          exit(0);
        }
      }
    } catch (error) {
      if (mounted) setState(() => status = 'Ошибка обновления: $error');
    } finally {
      if (mounted) setState(() => updating = false);
    }
  }

  Future<void> openReleasePage() async {
    final raw = info?['html_url']?.toString() ??
        'https://github.com/Basil-AS/jackbox_client/releases';
    await launchUrl(Uri.parse(raw), mode: LaunchMode.externalApplication);
  }

  @override
  Widget build(BuildContext context) {
    final dark = FluentTheme.of(context).brightness == Brightness.dark;
    final available = info?['update_available'] == true;
    final signed = info?['signed_bundle'] == true;
    final notes = (info?['notes']?.toString() ?? '').trim();
    final surface = dark ? const Color(0xff1e2d35) : const Color(0xfff4f8f7);
    final border = dark ? const Color(0xff384d57) : const Color(0xffd0dedb);
    final accent = dark ? const Color(0xff79ddb8) : const Color(0xff116e52);

    return ContentDialog(
      constraints: const BoxConstraints(maxWidth: 640, maxHeight: 580),
      title: const Text('Обновления Jackbox Client'),
      content: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Container(
              width: double.infinity,
              padding: const EdgeInsets.all(14),
              decoration: BoxDecoration(
                color: surface,
                border: Border.all(color: available ? accent : border),
                borderRadius: BorderRadius.circular(12),
              ),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    status,
                    style: const TextStyle(fontSize: 15, fontWeight: FontWeight.w600),
                  ),
                  if (info != null) ...[
                    const SizedBox(height: 8),
                    Text(
                      'Текущая версия: ${info!['current_version']}   ·   Последняя на GitHub: ${info!['latest_version']}',
                      style: const TextStyle(fontSize: 13),
                    ),
                    const SizedBox(height: 6),
                    Text(
                      signed
                          ? 'Проверка: SHA-256 + GitHub Release digest + подпись Sigstore OIDC'
                          : 'Проверка: SHA-256 + GitHub Release digest',
                      style: TextStyle(fontSize: 12, color: accent),
                    ),
                  ],
                ],
              ),
            ),
            if (checking || updating) ...[
              const SizedBox(height: 12),
              const ProgressBar(),
            ],
            if (notes.isNotEmpty) ...[
              const SizedBox(height: 14),
              const Text('Что нового', style: TextStyle(fontWeight: FontWeight.w600)),
              const SizedBox(height: 6),
              Container(
                width: double.infinity,
                padding: const EdgeInsets.all(12),
                decoration: BoxDecoration(
                  color: surface,
                  border: Border.all(color: border),
                  borderRadius: BorderRadius.circular(10),
                ),
                child: SelectableText(notes, style: const TextStyle(fontSize: 13)),
              ),
            ],
          ],
        ),
      ),
      actions: [
        Button(
          onPressed: (checking || updating) ? null : openReleasePage,
          child: const Text('GitHub Releases'),
        ),
        if (available)
          FilledButton(
            onPressed: (checking || updating) ? null : apply,
            child: const Text('Скачать, проверить и обновить'),
          )
        else
          Button(
            onPressed: (checking || updating) ? null : check,
            child: const Text('Проверить снова'),
          ),
        Button(
          onPressed: updating ? null : () => Navigator.pop(context),
          child: const Text('Закрыть'),
        ),
      ],
    );
  }
}
