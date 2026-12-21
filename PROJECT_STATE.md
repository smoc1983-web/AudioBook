# AudioBook · 21.12.2026
- Опубликована 4.2.151. На S24 подтверждена установка 4.2.152 с сохранением библиотеки и позиций.
- Кандидат 4.2.153 (100153), коммит 3098154. [Проверки прошли](https://github.com/smoc1983-web/AudioBook/actions/runs/50852175400). [APK в ZIP](https://github.com/smoc1983-web/AudioBook/actions/runs/50852175400/artifacts/17462037703). Ждём ручной проверки на S24. Публикация не разрешена.
- Проверен один универсальный файл для обоих эмуляторов. Сверять SHA-256 по docs/PROJECT-LOG.md. Не пересобирать для выдачи.
- Папка восстанавливается по актуальному URI. Аудиопоиск и сверка цикла выполняются параллельно.
- Выборочная проверка без APK — `gradle --build-cache -I scripts/no-apks.gradle -PaudiobookChannel=main :app:testDebugUnitTest --tests '*LibraryRootRulesTest' --tests '*AbSearchCoordinatorTest'`.
