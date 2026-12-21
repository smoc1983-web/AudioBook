# AudioBook · 21.12.2026
- [4.2.151](https://github.com/smoc1983-web/AudioBook/releases/tag/preview-v100151), пакет `com.audiobookdownloader.preview`. [Основной CI 731e4b3](https://github.com/smoc1983-web/AudioBook/actions/runs/50717868298) прошёл. Подпись сохранена.
- Поиск, «В дорогу», перемотка, обмен карточкой и выборочный перенос позиций выпущены. Обновление с 4.2.150 проверено на эмуляторе Android 17. Парсер 4.2.150 видит обновление, включая ARM64.
- Проверяется и публикуется один универсальный APK. Служебные модули только в CI. При сбое публикации повторять только неудачные задания. Автопродолжение отключено.
- Проверка исходников без APK — `python3 current/check.py && node current/tests/test-additional-sources.cjs && node current/tests/test-nova-sources.cjs` в полном checkout. Подробности в docs/PROJECT-LOG.md.
