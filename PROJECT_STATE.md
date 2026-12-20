# AudioBook · 20.12.2026
- У пользователей [4.2.150](https://github.com/smoc1983-web/AudioBook/releases/tag/preview-v100150), пакет `com.audiobookdownloader.preview`.
- `improve/retry-sources` · проверенный код 03dc5b6. Поиск, «В дорогу», буфер, быстрые перемотки, обмен карточкой и выбор позиций. [CI 03dc5b6](https://github.com/smoc1983-web/AudioBook/actions/runs/50637263599) прошёл. Выпуск остановлен. Нужен стенд с готовым подписанным upgradeProbe и проверкой релизного APK без сборки тестового приложения. См. docs/PROJECT-LOG.md.
- Сборка APK отделена от проверки кода. Перед выпуском нужны установка поверх предыдущей версии, миграция и проверка интерфейса на подписанном файле.
- Локальная проверка без APK — `python3 current/check.py && node current/tests/test-additional-sources.cjs && node current/tests/test-nova-sources.cjs` в чистой рабочей копии.
- [Проверка поиска](https://github.com/smoc1983-web/AudioBook/actions/runs/50607350699) и [проверка test](https://github.com/smoc1983-web/AudioBook/actions/runs/50607096487) прошли. Изменения поиска не опубликованы.
