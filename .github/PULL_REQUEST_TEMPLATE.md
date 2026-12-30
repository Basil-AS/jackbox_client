## Что изменено
- Краткое описание изменений и затронутых компонентов (Android / Desktop CLI / CI / Docs).

## Проверки
- [ ] `bash scripts/test-core.sh`
- [ ] `python3 -m unittest discover -s tests -p 'test_*.py' -v`
- [ ] `./gradlew --no-daemon :app:assembleDebug :app:lintDebug :app:assembleDebugAndroidTest`
- [ ] Проверено отсутствие личных данных, реальных путей, IP, токенов и служебных файлов агента (`.agents/`, `.agent/`, локальных `GEMINI.md`)
