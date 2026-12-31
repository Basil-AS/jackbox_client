# Публикация стабильных версий

CI на PR проверяет настольные сборки и Android, включая автономные инструментальные тесты на эмуляторе. С основной ветки новая версия публикуется только после всех проверок и сборки **APK с постоянным закрытым ключом**. Неподписанный APK или preview больше не публикуются в Releases. Debug APK остаётся только CI-артефактом для разработки.

## Однократная настройка подписи

На доверенном компьютере владельца репозитория установите JDK, OpenSSL и GitHub CLI, затем выполните из репозитория:

```sh
gh auth login --hostname github.com
bash scripts/setup-signing.sh
```

Скрипт создаёт закрытый ключ и случайный пароль вне репозитория, отправляет их напрямую в защищённые GitHub Actions Secrets и запускает workflow. Существующий ключ и секреты не перезаписываются. Храните отдельные защищённые резервные копии ключа и пароля; их потеря сделает обычные обновления APK невозможными. Не публикуйте или пересылайте их в чатах.

Если скрипт прерван после генерации ключа, не генерируйте другой. Используйте тот же файл `release.p12`, пароль и alias `jackbox`, настройте недостающие секреты через `gh secret set`:

- `ANDROID_KEYSTORE_B64`: base64 закрытого keystore (без переносов строк).
- `ANDROID_STORE_PASSWORD`: пароль.
- `ANDROID_KEY_ALIAS`: alias ключа.
- `ANDROID_KEY_PASSWORD`: пароль ключа.

Проверьте все четыре секрета и запустите `gh workflow run ci.yml`. Для уже опубликованного стабильного APK используйте его исходный ключ; CI сравнивает сертификат с предыдущей стабильной версией. Не храните ключ в git, артефактах CI или общедоступном хранилище.

## Obtainium

Добавляйте URL репозитория `https://github.com/Basil-AS/jackbox_client` как GitHub-источник. Стабильный выпуск должен содержать один APK `jackbox-check-VERSION.apk`, распознанный как обычный релиз (не draft и не prerelease). Если Obtainium сообщает, что релиз не найден, проверьте наличие релиза и APK на странице Releases. Только тестовые preview могут не отображаться при стандартных настройках. Не меняйте ключ для решения проблемы обновления. Старый preview с другим applicationId не заменяет стабильное приложение.

## Состав выпуска

- `jackbox-check-VERSION.apk` для Android 8+ с постоянным applicationId и проверенной подписью.
- `jackbox-desktop-VERSION-windows-x64.zip`, `-macos-arm64.zip`, `-macos-x64.zip`, `-linux-x64.zip`: CLI с Python внутри; системный curl 7.70+ остаётся необходимым.
- `jackbox-desktop-VERSION-source.zip`: переносимые Python-скрипты и пусковые файлы.
- `jackbox-launcher-VERSION-windows-x64.zip`, `-macos-arm64.zip`, `-macos-x64.zip` и `-source.zip`: GUI на основе GPL-3.0 Jackbox Utility, включая соответствующие исходники.
- `SHA256SUMS.txt`, `SHA256SUMS.txt.sigstore.json`, `jackbox-client-VERSION.spdx.json`, `ANDROID-CERTIFICATE.txt`: контрольные суммы, Sigstore OIDC-подпись GitHub Actions, SPDX SBOM и SHA-256 сертификата Android.

Проверка SHA-256 на macOS: `shasum -a 256 -c SHA256SUMS.txt`; на Linux: `sha256sum -c SHA256SUMS.txt`; на Windows: `Get-FileHash -Algorithm SHA256 <имя-файла>`. Проверка криптографической подписи GitHub OIDC (Sigstore Cosign):

```sh
cosign verify-blob \
  --bundle SHA256SUMS.txt.sigstore.json \
  --certificate-oidc-issuer https://token.actions.githubusercontent.com \
  --certificate-identity "https://github.com/Basil-AS/jackbox_client/.github/workflows/ci.yml@refs/heads/master" \
  SHA256SUMS.txt
```

Сравните сертификат с предыдущим доверенным выпуском. Настольные исполняемые файлы не подписаны Authenticode/Developer ID и не нотарифицированы Apple. Проверяйте происхождение, подпись и суммы; при ограничениях политики используйте архив исходников.

Для новой версии обновите `version.properties` (включая монотонный versionCode) и `CHANGELOG.md`. Существующие релизы не перезаписываются. JDK 21, Android SDK 36, Build Tools 36.0.0, Python 3.12. CI не обращается к игровым комнатам.


## Аттестация сборок GitHub

Для файлов стабильного выпуска создаётся криптографически подписанная аттестация происхождения. Независимая проверка: `gh attestation verify ASSET --repo Basil-AS/jackbox_client`.
Аттестация подтверждает происхождение из GitHub Actions, но не заменяет Windows Authenticode или нотарификацию Apple Developer ID. Android APK отдельно подписывается постоянным ключом приложения.
