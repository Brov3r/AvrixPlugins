[Главная](../wiki-language.md) > [Документация](wiki-main.md) > Локализация плагинов

## 🌍 Локализация плагинов

Положите по одному UTF-8 JSON-файлу на язык в `src/main/resources/lang/`. Имя файла — код языка Project Zomboid. Например:

| Файл | Содержимое |
|---|---|
| `lang/EN.json` | `{"welcome": "Welcome, %1!"}` |
| `lang/RU.json` | `{"welcome": "Добро пожаловать, %1!"}` |

Загрузите словари один раз в игровом потоке. `load(data)` берёт ID и JAR из `PluginData` и находит все `lang/*.json`. Чтобы добавить язык, достаточно положить рядом ещё один файл.

```java
import com.avrix.api.localization.PluginTranslations;
import com.avrix.plugins.PluginData;

// Внутри класса плагина:
private PluginTranslations messages;

@Override
public void onInitialize(PluginData data) {
    messages = PluginTranslations.load(data);
}

public String welcome(String playerName) {
    return messages.get("welcome", playerName);
}
```

Для аргументов используйте `%1`–`%9`, для знака процента — `%%`. Если строки нет в выбранном языке, игра ищет её в базовых языках, затем в языке по умолчанию. Если ключ не найден нигде, `get` возвращает полный игровой ключ (в режиме отладки возможен префикс). После перезагрузки переводов игры повторно вызывать `load` не нужно.

Если JAR недоступен, словари отсутствуют или один из них некорректен, `load` выбрасывает `UncheckedIOException`, не регистрируя часть набора. Для словаря по нестандартному пути доступен `PluginTranslations.register(pluginId, language, resourceUrl)`.

Чтобы загрузить все языки из папки, используйте `load(data, directory)`. Папка не сканируется рекурсивно; файлы должны называться `<LANGUAGE>.json`:

```java
Path langDirectory = data.getDataDirectory().orElseThrow().resolve("lang");
messages = PluginTranslations.load(data, langDirectory);
```

`load(data)` и `load(data, directory)` заменяют ранее зарегистрированные словари плагина, поэтому удалённые ключи
не остаются после перезагрузки. Чтобы наложить внешние словари поверх встроенных, сначала вызовите
`PluginTranslations.load(data)`, затем `PluginTranslations.registerDirectory(data.id(), directory)`. Для полной
замены одного языка или всего словаря плагина используйте `replace(pluginId, language, resourceUrl)` или
`replaceDirectory(pluginId, directory)`. Для одного ключа используйте
`replaceKey(pluginId, language, key, value)`. Загрузка из папки сначала проверяет все файлы и только потом
публикует словари, поэтому ошибка в одном файле не регистрирует часть набора.

### Получение перевода из Lua

После регистрации словарей в Java используйте глобальные функции игры. Здесь `my-plugin` — ID из `metadata.yml`, а `welcome` — ключ из JSON выше:

```lua
local prefix = "UI_Avrix:my-plugin:"
local function greeting(playerName)
    return getTextOrNull(prefix .. "welcome.vip", playerName)
        or getText(prefix .. "welcome", playerName)
end

local message = greeting("Alex")
-- С русским словарём: «Добро пожаловать, Alex!»
```

`getTextOrNull` возвращает `nil`, если ключа нет ни в одном подходящем языке. Поэтому необязательный `welcome.vip` можно заменить обычным `welcome`. У `getText` отсутствующий ключ сам становится текстом, и `or` в этом случае не сработает.

Чтобы игрок увидел текст на своём языке, вызывайте `greeting` на клиенте, где загружены словари плагина. Вызов на сервере использует язык сервера.
