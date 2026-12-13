[Главная](../wiki-language.md) > [Документация](wiki-main.md) > Локализация плагинов

## 🌍 Локализация плагинов

[Именованные плейсхолдеры](#-именованные-плейсхолдеры) · [Обновление словарей](#-обновление-словарей) ·
[Кэш строк](#-кэш-строк) · [Перевод из Lua](#-получение-перевода-из-lua) · [События](wiki-events.md)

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

Для аргументов используйте `%1`–`%9`, для знака процента — `%%`. Если строки нет в выбранном языке, поиск идёт
по базовым языкам, затем по языку по умолчанию. Если ключ отсутствует везде, `get` возвращает полный игровой ключ
(в режиме отладки возможен префикс). В коде отрисовки пользуйтесь `messages.get(...)`: во время перезагрузки
он читает предыдущий готовый снимок, а затем новый. Повторно вызывать `load` при перезагрузке игры не нужно.

### 🧩 Именованные плейсхолдеры

В готовом тексте можно смешивать именованные токены вроде `%player_name%` с `%1`–`%9`. Передайте игрока
в контексте и вызовите `getResolved`:

```java
String line = messages.getResolved("welcome", PlaceholderContext.of(player), 3);
```

Для `{"welcome": "Добро пожаловать, %player_name%! Новых отчётов: %1."}` получится
`Добро пожаловать, Alex! Новых отчётов: 3.` Именованные значения читаются сначала из контекста, затем из
зарегистрированных [плейсхолдеров](wiki-placeholders.md); `%1`–`%9`, `%%` и однопроходная подстановка работают
так же, как в `get`.

### 📂 Обновление словарей

Если JAR недоступен, словари отсутствуют или один из них некорректен, `load` выбрасывает `UncheckedIOException`.
Рабочий набор останется на месте. Проверьте, что файл закодирован в UTF-8 и содержит ровно один JSON-объект:
имена и значения в двойных кавычках, без повторных ключей, комментариев и запятой после последней записи.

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
`replaceKey(pluginId, language, key, value)`. Чтобы добавить или заменить отдельные значения из одного JSON,
вызовите `register(pluginId, language, resourceUrl)`. Все изменения словарей выполняйте в игровом потоке.

### 🔄 Кэш строк

Если плагин хранит готовые подписи, обновляйте их после `Avrix_TranslationsUpdated`. Добавьте импорты
`AvrixEvents`, `EventManager` и `SubscribeEvent` из `com.avrix.api.events`. В классе плагина с полем `messages`
из первого примера это выглядит так:

```java
private volatile String actionLabel;

@Override
public void onInitialize(PluginData data) {
    messages = PluginTranslations.load(data);
    refreshLabels();
    EventManager.register(this);
}

@SubscribeEvent(AvrixEvents.TRANSLATIONS_UPDATED)
private void onTranslationsUpdated(String languageCode) {
    refreshLabels();
}

private void refreshLabels() {
    actionLabel = messages.get("action.label");
}

@Override
public void onShutdown() {
    EventManager.unregister(this);
}
```

Для этой подписи добавьте в словарь, например, `"action.label": "Открыть хранилище"`. Событие приходит после
того, как игра загрузила переводы и Avrix вернул словари плагинов, либо один раз после операции, которая
действительно изменила доступные строки. Загрузка нескольких языков из каталога даёт одно уведомление.
Правка неактивного языка, правка без видимого результата и ошибка чтения уведомления не дают.
`languageCode` — текущий код языка этого клиента или сервера, например `RU`. В обработчике перечитывайте строки:
если он сам изменит словарь, вложенного уведомления не будет.

### 🌙 Получение перевода из Lua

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
