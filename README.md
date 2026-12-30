<div align="center">

# Jackbox Client

**Независимый тестер доступности Jackbox для Android, Windows и macOS**

<a href="https://github.com/Basil-AS/jackbox_client/releases"><img alt="Get it on GitHub" src="https://img.shields.io/badge/Get%20it%20on-GitHub-181717?style=for-the-badge&amp;logo=github&amp;logoColor=white" height="48"></a>
<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium%3A%2F%2Fadd%2Fhttps%3A%2F%2Fgithub.com%2FBasil-AS%2Fjackbox_client"><img alt="Get it on Obtainium" src="assets/badge_obtainium.png" height="48"></a>

[![CI](https://github.com/Basil-AS/jackbox_client/actions/workflows/ci.yml/badge.svg)](https://github.com/Basil-AS/jackbox_client/actions)
[![Releases](https://img.shields.io/github/v/release/Basil-AS/jackbox_client?include_prereleases)](https://github.com/Basil-AS/jackbox_client/releases)
[![License: MIT](https://img.shields.io/badge/license-MIT-green.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8%2B-3DDC84?logo=android&logoColor=white)](#android)
[![Windows](https://img.shields.io/badge/Windows-10%2F11-0078D4?logo=windows)](#windows-и-macos-команды)
[![macOS](https://img.shields.io/badge/macOS-supported-111111?logo=apple)](#windows-и-macos-команды)

</div>

Независимый инструмент для поиска доступной связки игрового сервера Jackbox и браузерного контроллера. Проверяет сеть **с вашего устройства**, а не с удалённого мониторинга. Поддерживает Android, Windows и macOS.

## Скачать

[**Релизы — APK и скрипты**](https://github.com/Basil-AS/jackbox_client/releases)

- **Android 8+**: скачайте APK, установите, нажмите «Проверить всё». Не требуется аккаунт.
- **Windows 10/11**: распакуйте архив desktop, установите Python 3.10+ при необходимости и запустите `check-windows.cmd`.
- **macOS**: распакуйте архив desktop, установите Python 3.10+ при необходимости и запустите `check-macos.command` через Terminal. При необходимости выдайте право запуска: `chmod +x check-macos.command`.
- **Obtainium**: добавьте репозиторий кнопкой выше или вставьте `https://github.com/Basil-AS/jackbox_client` вручную в приложение. Стабильные APK с постоянной подписью предназначены для автоматических обновлений. Для preview при необходимости включите предварительные релизы; обновление поверх старого preview не гарантируется.
- Для настольной версии нужен системный curl 7.70+ (`curl --version`; в PowerShell — `curl.exe --version`).

APK с суффиксом `preview` — тестовая сборка, не предназначенная для надёжных обновлений поверх предыдущей установки. Стабильный APK требует настроенного ключа подписи релизов. При необходимости удалите старую preview-сборку перед установкой новой, учитывая, что это удалит её данные.

## Возможности

| | Android | Windows | macOS |
|---|:---:|:---:|:---:|
| HTTPS, Ecast и Blobcast | ✓ | ✓ | ✓ |
| p50, p95 и стабильность | ✓ | ✓ | ✓ |
| Рекомендация связки | ✓ | ✓ | ✓ |
| DNS / TCP / TLS / IP назначения | — | ✓ | ✓ |
| Настройка Steam и откат | — | ✓ | ✓ |
| Выбор резервного backend при запуске (экспериментально) | — | ✓ | ✓ |

## Что проверяется

| Тип | Адреса |
|---|---|
| Контроллеры | `jackbox.fun` (What If?), `jackbox.ru`, `jackbox.su`, `jack.trgu.ru`, `jackbox.tv` (официальный) |
| Неподтверждённые контроллеры | `jb.klucva.tv`, `jackbox.website` — только диагностика, без рекомендации |
| Альтернативные игровые серверы | `jb-ecast.klucva.ru` (Клюква), `server.rujackbox.loamfy.com` (RuJackbox), `jb-ecast.klucva.ru:38203` (альтернативный порт) |
| Официальные игровые серверы | `ecast.jackboxgames.com` (Ecast), `blobcast.jackboxgames.com` (Blobcast) |
| Каталоги переводов | `whatif.one`, `the.jackbox.su`, `trgu.ru` |

Это стартовый список публичных адресов, а не утверждение, что все они активны или поддерживают все версии игры. Каталоги переводов не являются игровыми серверами. Инструмент не скачивает и не распространяет игры, переводы или ресурсы Jackbox.

## Android

- Одна кнопка: параллельные пробы HTTPS и API (3 замера; расширенный режим — 5).
- p50, p95, максимум, количество успешных запросов, HTTP/сетевые ошибки.
- Рекомендация альтернативного сервера и контроллера, копирование параметра запуска Steam.
- Детали по каждому адресу, остановка, частичные результаты, системная отправка текстового отчёта только по кнопке.
- Нативный интерфейс, светлая/тёмная тема; без рекламы, аккаунтов, аналитики или отдельного сервера проекта.
- Обычный тест ограничен бюджетом 30 секунд; расширенный — 60 секунд. Незавершённые пробы не засчитываются как успешные.

## Windows и macOS: команды

Выполняйте из распакованного каталога `desktop`. Для проверки Steam закрывать не нужно.

**macOS (fish):**

```fish
python3 jackboxctl.py test
python3 jackboxctl.py test --samples 5
```

**Windows (PowerShell):**

```powershell
py -3 .\jackboxctl.py test
py -3 .\jackboxctl.py test --samples 5
```

Дополнительно настольная версия показывает DNS, TCP, TLS и IP назначения. Результаты остаются локально. Не публикуйте личные отчёты без проверки.

### Массовая настройка Steam

**Полностью завершите Steam** перед записью. Начните с предварительного просмотра, затем одного пакета. Пример macOS:

```fish
python3 jackboxctl.py set klucva --dry-run
python3 jackboxctl.py set klucva --pack 3
# После проверки запуска и комнаты снова закройте Steam:
python3 jackboxctl.py set klucva
```

Windows:

```powershell
py -3 .\jackboxctl.py set klucva --dry-run
py -3 .\jackboxctl.py set klucva --pack 3
py -3 .\jackboxctl.py set klucva
```

Режимы: `klucva`, `rujackbox`, `klucva-port`, `official` (убрать переопределение), `best` (выбрать доступный API сейчас), `auto` (экспериментально выбрать API при следующем запуске игры).

```fish
python3 jackboxctl.py set best --dry-run
python3 jackboxctl.py set best
python3 jackboxctl.py restore --dry-run
python3 jackboxctl.py restore
```

В Windows вместо `python3` используйте `py -3`. Скрипт ищет установленные Party Pack по локальным Steam-манифестам, учитывает дополнительные библиотеки, сохраняет остальные параметры запуска и полную резервную копию VDF. При конфликте с внешней правкой останавливается. Можно ограничить изменение `--pack N` или выбрать локальный аккаунт через `--account`. Для нестандартной установки задайте `JACKBOX_STEAM_DIR`.

**Экспериментальное резервирование:** `set auto --pack 3 --dry-run`, затем без `--dry-run`. Использует `%command%` и абсолютный путь к локальному скрипту; не переносите его после настройки. Применяйте только после теста на одном пакете, поскольку Steam и разные игры могут по-разному обрабатывать wrapper. Если API не отвечает, автоматический запуск не продолжится. Восстановление — `restore --pack 3` при закрытом Steam. Не переключает сервер у уже открытой комнаты.

### Проверка своей комнаты

После создания комнаты можно проверить **только собственный** код (пример-заглушка):

```fish
python3 jackboxctl.py room ABCD --backend klucva
```

Это проверка ответа API и CORS, а не полноценное подключение браузерного контроллера. Не проверяйте чужие комнаты.

## Методика и ограничения

- HTTPS GET корневой страницы для контроллеров и каталогов; для серверов также GET `/api/v2/rooms/0000` и/или `/room/0000`. Используется намеренно неигровой код, комнаты не создаются и не перебираются.
- API-проба считается успешной при HTTP 200/400/404/422 с JSON-объектом. Это лишь подтверждение ответа маршрута. Стабильный HTTPS без API показан отдельно и **не используется для автоматического изменения Steam**.
- p50 — медиана времени до ответа (Android — до заголовков, desktop — TTFB curl), p95 — 95-й перцентиль; при малом числе проб это фактически максимум. Оценка учитывает хвост задержки и долю ошибок. Рекомендация требует выполнения всех запланированных проб.
- При близких результатах предпочтение Клюкве на стандартном порту и контроллеру What If?; альтернативный порт — резерв с дополнительной проверкой совместимости. Для RuJackbox предлагаем `jackbox.fun` или `jackbox.ru`; остальные пары не считаются подтверждёнными.
- TLS проверяется средствами ОС, перенос только по HTTPS, без обхода сертификатов. Запросы лёгкие и ограничены количеством попыток; не нагрузочный тест.
- Доступность API не равна совместимости с конкретной игрой, успешному WebSocket, нагрузке реального сервера или игровому RTT. Проверьте создание комнаты и вход с телефона. Работа полностью без интернета требует отдельного локального игрового сервера и контроллера — этот проект их не разворачивает.

## Сборка и тестирование

JDK 17, Android SDK 36 и Build Tools 36.0.0, Python 3.10+.

```sh
./gradlew :app:assembleDebug :app:lintDebug :app:assembleDebugAndroidTest
bash scripts/test-core.sh
python3 -m unittest discover -s tests -p 'test_*.py' -v
```

В Windows для Gradle используйте `gradlew.bat`. Для запуска инструментального smoke-теста на подключённом эмуляторе/устройстве: `./gradlew :app:connectedDebugAndroidTest`.

- `app/` — нативный Java Android-клиент.
- `desktop/` — CLI и запускаемые скрипты.
- `tests/` — автономные тесты ранжирования, сетевых результатов, VDF, отката и конфликтов.
- `.github/workflows/ci.yml` — проверки Android, тесты desktop на Windows/macOS/Linux и автоматическая публикация APK/ZIP/SHA-256.

См. [CHANGELOG](CHANGELOG.md), [настройку публикации](docs/releasing.md), [политику безопасности](SECURITY.md).

Значок Obtainium предоставлен [проектом Obtainium](https://github.com/ImranR98/Obtainium), способ подключения описан в [документации Obtainium](https://wiki.obtainium.imranr.dev/deep_links/).

Проект не аффилирован с Jackbox Games, What If?, Клюквой, RuJackbox или другими перечисленными сервисами. Названия и домены используются для идентификации совместимых инструментов.
