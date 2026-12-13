# 💬 Команды чата и консоли

[← Документация](wiki-main.md) · [Права](wiki-permissions.md) · [События](wiki-events.md) · [English](../en-US/wiki-commands.md)

- [Добавить серверную команду](#add-command)
- [Найти команду или разобраться с конфликтом](#find-command)
- [Просматривать страницы /help](#help-pages)
- [Выбрать, где проверять доступ](#check-access)
- [Сбросить задержки команд](#reset-cooldown)
- [Отследить команды и сообщения чата](#watch-chat)
- [Оформить объявление сервера](#format-chat)

<a name="add-command"></a>

## 🧰 Добавить серверную команду

Подключите этот плагин на сервере. В чате попробуйте `!greet "Miss Bekket"`, `!hi "Miss Bekket"` и `!greet status`.
Первые две строки вызывают одну команду, последняя — её подкоманду `status`.

```java
import com.avrix.api.commands.Command;
import com.avrix.api.commands.CommandContext;
import com.avrix.api.commands.CommandInfo;
import com.avrix.api.commands.CommandManager;
import com.avrix.api.commands.CommandScope;
import com.avrix.api.commands.Subcommand;
import com.avrix.plugins.Plugin;
import com.avrix.plugins.PluginData;
import java.util.Map;

public final class GreetingPlugin implements Plugin {
    @Override
    public void onInitialize(PluginData data) {
        CommandManager.register(this, new Greet());
    }

    @Override
    public void onShutdown() {
        CommandManager.unregisterAll(this);
    }

    @CommandInfo(name = "greet", prefix = "!", aliases = {"hi"}, scope = CommandScope.BOTH,
            description = "Greets a player", usage = "!greet <name> | !greet status", cooldown = 3)
    private static final class Greet implements Command {
        @Override
        public String execute(CommandContext context) {
            return "Hello, " + context.getString(0, context.senderName()) + "!";
        }

        @Override
        public Map<String, Subcommand> subcommands() {
            return Map.of("status", context -> "Greetings are enabled.");
        }
    }
}
```

В терминале или RCON запустите `!greet "Miss Bekket"`. Имя без префикса, `greet`, сработает там, если оно однозначно
и в игре нет одноимённой команды. В обработчике `context.source().type()` отличает `CONSOLE` от `RCON`.
Если параметры берутся из конфига, соберите имя, префикс и алиасы через `CommandMetadata.builder()` и передайте
результат в `CommandManager.register(owner, command, metadata)`.

Avrix разбирает аргументы после того, как находит зарегистрированную команду. Имена с пробелами и апострофами
заключайте в двойные кавычки; двойную кавычку внутри них экранируйте как `\"`. При ошибке в синтаксисе своей
команды Avrix ответит с ошибкой. Штатный ввод вроде `servermsg Don't restart` разбирает сама игра.

<a name="find-command"></a>

## 🔎 Найти команду или разобраться с конфликтом

- **Посмотреть одну команду:** введите `/help !hi` или `/help !greet`. Оба запроса покажут описание и синтаксис
  `!greet`. Указывайте префикс, если одинаковый алиас есть у разных префиксов. Постраничный список описан в разделе
  [Просматривать страницы /help](#help-pages).
- **Проверить регистрацию:** посмотрите `CommandManager.getDescriptor("!hi")` или
  `CommandManager.getCommands().keySet()`. Если алиаса нет, проверьте журнал регистрации. При конфликте
  сочетание префикса и имени остаётся у первой команды, даже если обе реализованы одним Java-классом.
  Если имя команды с префиксом по умолчанию совпадает с триггером другой команды с явным префиксом, видны обе:
  например `/@foo` и `@foo`. Обращайтесь к нужной по полному триггеру.
- **Заменить или удалить команду:** чтобы заменить экземпляр, зарегистрируйте тот же класс с теми же основным
  триггером и владельцем. Для `unregister(...)` указывайте полный триггер, например `!greet` или `/@foo`,
  чтобы имя, общее для разных префиксов, было однозначным; вызов уберёт команду и её алиасы. Для массового
  удаления используйте `unregisterAll(owner)`, а не перебор триггеров: он удалит весь набор владельца до вызова
  обработчиков удаления.
- **Сохранить штатную команду:** используйте свой префикс для команды с таким же именем. Для намеренной
  замены штатной команды со слешем нужен `overrideVanilla = true`.
- **Перевести справку:** для `description` или `usage` укажите [загруженный ключ `UI_`](wiki-localization.md).
  После смены языка запросите новый дескриптор, чтобы получить текст на этом языке.

<a name="help-pages"></a>

## 📖 Просматривать страницы /help

`/help` и `/help 1` показывают первые 10 пунктов единого списка: сначала доступные штатные команды, затем доступные
Avrix-команды после фильтрации по scope, правам и capabilities. `/help 2` показывает следующие 10 пунктов списка. `/help <имя>`
сохраняет справку по одной команде и принимает алиасы, например `/help !hi`. Чтобы обратиться к Avrix-команде с
числовым именем, добавьте перед именем слеш: `/help /2` выберет команду `2`, а `/help 2` запросит вторую страницу.
Страница меньше 1 или больше последней отклоняется сообщением о неверной странице.

<a name="check-access"></a>

## 🔐 Выбрать, где проверять доступ

Регистрируйте игровые и административные действия на **сервере**. Добавьте, например,
`permission = {"example.greet"}` и выдайте право нужному игроку или группе в [permissions.yml](wiki-permissions.md).
Для серверной команды игрока можно также задать нативную возможность, например `Capability.AdminChat`.
Достаточно совпадения права **или** capability. Дополнительные ограничения подкоманды проверяются после основной.

Локальные действия интерфейса регистрируйте на **клиенте**. Если клиент знает введённую команду, он выполнит её у
себя. Клиент проверяет нативные capabilities роли локального игрока; серверные права Avrix на клиент не передаются
и не открывают локальный доступ. Локальная проверка capability не авторизует действие на сервере. Если команда
не доходит до сервера, проверьте, не зарегистрирован ли тот же триггер на клиенте, а для своего префикса —
доступен ли выбранный канал. Незнакомая строка с кастомным префиксом остаётся сообщением чата; незнакомую Avrix
команду со слешем обрабатывает игра.

`CHAT` разрешает команды от онлайн-игроков и локального клиента, `CONSOLE` — от терминала и RCON,
`BOTH` — от обеих групп. Терминал и RCON пропускают проверки прав, capabilities и задержек, но соблюдают scope.

<a name="reset-cooldown"></a>

## ⏱ Сбросить задержки команд

`CommandManager.resetCooldown(...)` и `resetCooldowns(...)` удаляют активные таймеры задержек в текущей JVM и
возвращают число удалённых. Таймеры других процессов и клиентов не затрагиваются.

```java
import com.avrix.api.commands.CommandManager;

int forUser = CommandManager.resetCooldown("!shop buy", "Brov3r");
int forPlayer = CommandManager.resetCooldown("!shop buy", player);
int forEveryone = CommandManager.resetCooldown("!shop buy");
int userAllPaths = CommandManager.resetCooldowns("Brov3r");
int playerAllPaths = CommandManager.resetCooldowns(player);
int everyoneAllPaths = CommandManager.resetCooldowns();
```

Путь команды содержит зарегистрированное имя или алиас и необязательный префикс; регистр не важен. Голый корень
`!shop` сбрасывает только корневую команду, `!shop buy` — только подкоманду `buy`. Имена игроков сравниваются без
учёта регистра. Настроенная длительность задержки не меняется: следующее использование запускает новый таймер.

Результат `0`, если сбрасывать нечего: повторный сброс после истечения таймера, пустой или неверный путь,
неизвестный или неоднозначный путь, лишние аргументы или неизвестный игрок.

<a name="watch-chat"></a>

## 🧭 Отследить команды и сообщения чата

Зарегистрируйте экземпляр обработчика вызовом `EventManager.register(listener)` на сервере и удалите подписку при
остановке плагина. Пример пишет в журнал маршрут сообщения без содержимого. При ошибке команды найдите в журнале
короткий идентификатор из ответа.

```java
import com.avrix.api.chat.ChatMessageRouted;
import com.avrix.api.commands.CommandContext;
import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.SubscribeEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class ChatDiagnostics {
    private static final Logger LOGGER = LoggerFactory.getLogger(ChatDiagnostics.class);

    @SubscribeEvent(AvrixEvents.CHAT_MESSAGE_ROUTED)
    void onRouted(ChatMessageRouted message) {
        LOGGER.info("Chat routed: source={}, channel={}", message.source(), message.channel());
    }

    @SubscribeEvent(AvrixEvents.COMMAND_SUCCESS)
    void onCommand(CommandContext context, String path) {
        LOGGER.debug("Command completed: source={}, path={}", context.source().type(), path);
    }
}
```

`Avrix_ChatMessageRouted` передаёт один неизменяемый `ChatMessageRouted` после возврата штатного метода
маршрутизации, в том же серверном потоке и вне блокировки реестра чатов. Событие приходит один раз на сообщение,
в том числе для shout и whisper на этом пути. Оно не подтверждает, что клиент получил или показал сообщение.

- `PLAYER`: для `general`, `say` и `shout` доступны автор и текст после игрового фильтра слов. Для whisper,
  faction, safehouse, admin и остальных закрытых каналов `author()` и `text()` равны `null`; видны только
  источник и тип канала.
- `SERVER_ANNOUNCEMENT`: `channel()` равен `server`, `text()` содержит текст объявления до рендеринга на клиенте,
  а `author()` — необязательную подпись, заданную при отправке.
- Команды и их ответы (включая широковещательный результат броска кости или вытягивания карты), серверные
  сообщения одному соединению и сообщения из Discord не вызывают это событие. Сообщение, отправленное через
  `servermsg`, считается объявлением.

<a name="format-chat"></a>

## 🎨 Оформить объявление сервера

В серверном потоке отформатируйте свой текст и передайте его штатному методу объявления:

```java
import com.avrix.api.chat.ChatTextParser;
import zombie.network.chat.ChatServer;

String announcement = ChatTextParser.parse("<color:1,0,0>Restart</color> in five minutes.", "1,1,1");
ChatServer.getInstance().sendServerAlertMessageToServerChat(announcement);
```

Базовый цвет и цвет внутри `<color:...>` одинаково воспринимают `1,0,0` как ярко-красный. Для байтовых каналов
укажите однозначное значение, например `#010000` для красного канала со значением `1`. Отдельный метод
`ChatText.colorTag("1,0,0")` по-прежнему читает тройку целых чисел без тега как байты.
