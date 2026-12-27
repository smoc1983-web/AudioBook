# AudioBook · 27.12.2026

- [Выпуск 4.2.154](https://github.com/smoc1983-web/AudioBook/releases/tag/preview-v100154) (100154), com.audiobookdownloader.preview. Установка кандидата на S24 подтверждена владельцем.
- [CI ce5b376](https://github.com/smoc1983-web/AudioBook/actions/runs/50883523947) прошёл. В выборке полки 17 из 28 источников с подтверждённым запуском, включая art147053.
- Дальше уточнить отказ «Книги в Ухе», этапы четырёх тайм-аутов, пять пустых каталогов и один неподтверждённый плейлист. Подробности в [журнале](docs/PROJECT-LOG.md).
- Сохранить строгую проверку издания. Компактный ARM64 и проверка сетевого обновления на S24 остаются на следующий выпуск. Опубликованный универсальный APK не менять.
- Быстрая проверка обработчиков — `python3 current/check.py && node current/tests/test-additional-sources.cjs && node current/tests/test-nova-sources.cjs`.
