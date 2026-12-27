# LavaVisual

Клиентский визуальный мод для Minecraft 26.2 (Fabric): HUD, своё меню, косметика, звуки, музыка и миникарта.
Серверная часть не нужна, читерских функций нет.

Сейчас в репозитории только порт под 26.2 — `ports/mc26.2`. Остальные версии остались в старых ветках.

## Скачать

Готовые jar лежат в `artifacts/` после сборки в GitHub Actions:

- `lavavisual-1.0.2-mc26.2.jar` — обычный jar, его гоняет smoke-тест в CI;
- `lavavisual-1.0.2-mc26.2-protected.jar` — тот же мод после ProGuard (имена классов свёрнуты, отладка вырезана).

Киньте jar в папку `mods`. Нужны Minecraft 26.2, Fabric Loader 0.19.3+ и Fabric API 0.161.0+26.2.

## Сборка

```sh
ports/mc26.2/gradlew -p ports/mc26.2 build          # обычный jar в build/libs
ports/mc26.2/gradlew -p ports/mc26.2 obfuscateJar   # защищённый jar рядом
```

Push в ветку с изменениями в `ports/mc26.2/**` запускает workflow `mc26.2`: сборка, smoke-тест клиента, защищённый jar и публикация в `artifacts/`.

Лицензия MIT, см. `ports/mc26.2/LICENSE`.
