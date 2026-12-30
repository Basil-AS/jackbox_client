# Публикация

CI проверяет PR и изменения основной ветки. После успешных проверок основной ветки релиз создаётся автоматически, если тег `v<versionName>` ещё не существует. Источник версии — `version.properties`. Для новой версии обновите также changelog и versionCode.

Без ключа подписи публикуется предварительная debug-сборка с отдельным applicationId `org.jackboxcheck.availability.preview`. Её подпись может отличаться между запусками CI.

Для стабильной сборки настройте GitHub Actions repository secrets:
- `ANDROID_KEYSTORE_B64`: base64 существующего закрытого Android keystore;
- `ANDROID_STORE_PASSWORD`;
- `ANDROID_KEY_ALIAS`;
- `ANDROID_KEY_PASSWORD`.

Создайте и храните ключ вне репозитория. Все четыре секрета должны быть заданы одновременно. Не меняйте ключ для уже опубликованного стабильного applicationId. CI проверяет подпись APK и публикует контрольные суммы. Pre-release не перезаписывается: для следующего релиза увеличьте версию.

Проверка SHA-256 после загрузки:
- Linux: `sha256sum -c SHA256SUMS.txt`
- macOS: `shasum -a 256 -c SHA256SUMS.txt`
- Windows (PowerShell): `Get-FileHash -Algorithm SHA256 <имя-файла>` и сравнение с соответствующей строкой.

Релиз включает SPDX SBOM (`jackbox-client-<версия>.spdx.json`) и аттестацию происхождения сборки GitHub Artifact Attestations. Проверка подлинности артефакта через GitHub CLI: `gh attestation verify <имя-файла> --repo Basil-AS/jackbox_client`.

Подготовка инструментария: JDK 17, Android SDK 36, Build Tools 36.0.0. Бинарный Gradle Wrapper и дистрибутив закреплены контрольными суммами. CI не обращается к игровым серверам: тестовые ответы и Steam VDF синтетические.
