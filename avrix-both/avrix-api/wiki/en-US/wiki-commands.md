# 💬 Chat and console commands

[← Documentation](wiki-main.md) · [Permissions](wiki-permissions.md) · [Events](wiki-events.md) · [Русский](../ru-RU/wiki-commands.md)

- [Add a server command](#add-command)
- [Find a command or diagnose a conflict](#find-command)
- [Browse /help pages](#help-pages)
- [Choose where access is checked](#check-access)
- [Reset command cooldowns](#reset-cooldown)
- [Follow commands and routed chat](#watch-chat)
- [Format a server announcement](#format-chat)

<a name="add-command"></a>

## 🧰 Add a server command

Register this plugin on the server. In chat, try `!greet "Miss Bekket"`, `!hi "Miss Bekket"` and `!greet status`.
The first two use the same command; the last one invokes the `status` subcommand.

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

In the terminal or RCON, run `!greet "Miss Bekket"`. The bare name `greet` works there if the custom command is
unambiguous and the game has no command of that name. Use `context.source().type()` to distinguish `CONSOLE`
from `RCON` in a command handler. For commands created from configuration, pass `CommandMetadata.builder()`
with the configured name, prefix and aliases to `CommandManager.register(owner, command, metadata)`.

Avrix parses the arguments only after matching a registered trigger. Quote names containing spaces or apostrophes
with double quotes, and escape a literal double quote as `\"` inside them. A malformed Avrix command returns a syntax
error. Native input such as `servermsg Don't restart` goes to the game's parser.

<a name="find-command"></a>

## 🔎 Find a command or diagnose a conflict

- **Show one command:** try `/help !hi` or `/help !greet`. Both resolve to `!greet` and show its description and usage.
  Include the prefix when the same alias is used with several prefixes. For the paged command list, see
  [Browse /help pages](#help-pages).
- **See what was registered:** inspect `CommandManager.getDescriptor("!hi")` or
  `CommandManager.getCommands().keySet()`. If an alias is missing, look for a collision in the registration log.
  The first registration keeps the contested trigger, even when both implementations use the same Java class.
  When a default-prefix command's name equals another command's custom trigger, both are listed, for example
  `/@foo` and `@foo`; address either one by its full trigger.
- **Replace or remove a command:** register the same primary trigger and class with the same owner to replace it.
  Prefer a full trigger, for example `CommandManager.unregister("!greet")` or `/@foo`, so a name shared across
  prefixes is unambiguous; it removes that command and its aliases. For bulk removal, use `unregisterAll(owner)`
  instead of unregistering triggers one by one; it removes the owner's entire set before unregistration listeners
  are called.
- **Keep the native command:** use a custom prefix for a command that shares a name with a game command.
  Replacing a slash command intentionally requires `overrideVanilla = true`.
- **Translate help:** give `description` or `usage` a [loaded `UI_` translation key](wiki-localization.md).
  Obtain a fresh descriptor after a language change to see the translated text.

<a name="help-pages"></a>

## 📖 Browse /help pages

`/help` and `/help 1` show the first 10 entries of one combined list: accessible native commands first, then
accessible Avrix commands, filtered by scope, permissions and capabilities. `/help 2` shows the next 10 entries of
that list.
`/help <name>` keeps the targeted help for one command and accepts aliases, for example `/help !hi`. To target an
Avrix command with a numeric name, prefix the name with a slash: `/help /2` targets command `2`, while `/help 2`
requests page 2. A page below 1 or above the last page is rejected with an invalid-page notice.

<a name="check-access"></a>

## 🔐 Choose where access is checked

Register gameplay and administrative actions on the **server**. Add a node such as `permission = {"example.greet"}`
and grant it to the right player or group in [permissions.yml](wiki-permissions.md). Server player commands can
also require a native capability such as `Capability.AdminChat`. A matching node **or** capability grants access;
a subcommand with additional requirements checks those after the parent command.

Register local UI actions on the **client**. A locally registered trigger runs there first. Client commands can check
the native capabilities of the local player's role; Avrix server permission nodes are not sent to clients and cannot
grant local access. A local capability check never authorizes a server action. If a server command never arrives,
check for the same trigger registered locally, then check the selected chat channel for a custom prefix. An unknown
custom-prefixed line stays ordinary chat; slash commands unknown to Avrix continue through the game.

`CHAT` allows player and local client origins, `CONSOLE` allows the terminal and RCON, and `BOTH` allows both groups.
The terminal and RCON skip the permission, capability and cooldown checks but still obey the scope.

<a name="reset-cooldown"></a>

## ⏱ Reset command cooldowns

`CommandManager.resetCooldown(...)` and `resetCooldowns(...)` remove active cooldown timers in the current JVM and
return how many were removed. Timers of other processes and clients are untouched.

```java
import com.avrix.api.commands.CommandManager;

int forUser = CommandManager.resetCooldown("!shop buy", "Brov3r");
int forPlayer = CommandManager.resetCooldown("!shop buy", player);
int forEveryone = CommandManager.resetCooldown("!shop buy");
int userAllPaths = CommandManager.resetCooldowns("Brov3r");
int playerAllPaths = CommandManager.resetCooldowns(player);
int everyoneAllPaths = CommandManager.resetCooldowns();
```

A command path uses the registered name or an alias with an optional prefix, matched case-insensitively. The bare
root `!shop` targets only the root command; `!shop buy` targets only the `buy` subcommand. Usernames are compared
case-insensitively. The configured cooldown duration is unchanged: the next use starts a fresh timer.

The result is `0` when nothing is removed: a repeated reset after the timer is gone, a blank or invalid path, an
unknown or ambiguous command path, extra arguments, or an unknown user.

<a name="watch-chat"></a>

## 🧭 Follow commands and routed chat

Register an instance of this listener with `EventManager.register(listener)` on the server and unregister it on
shutdown. It logs the route without logging chat contents. For command errors, compare the response's short error ID
with the server log.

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

`Avrix_ChatMessageRouted` supplies one immutable `ChatMessageRouted` after the native route returns, on the same
server thread and outside the chat registry lock. The event fires once per routed message, including shout and
whisper on this path. It does not confirm that anyone received or rendered the message.

- `PLAYER`: for `general`, `say` and `shout`, the snapshot includes the author and the text after the game's
  word filter. For whisper, faction, safehouse, admin and other restricted channels, `author()` and `text()` are
  `null`; only the source and channel type are exposed.
- `SERVER_ANNOUNCEMENT`: `channel()` is `server`, `text()` is the broadcast text before client rendering, and
  `author()` is the optional label supplied by the announcement.
- Commands and their responses (including broadcast dice/card replies), direct server messages to one connection
  and Discord relay messages do not produce this signal. A deliberate broadcast such as `servermsg` still counts
  as an announcement.

<a name="format-chat"></a>

## 🎨 Format a server announcement

On the server thread, format a trusted announcement before passing it to the game's broadcast method:

```java
import com.avrix.api.chat.ChatTextParser;
import zombie.network.chat.ChatServer;

String announcement = ChatTextParser.parse("<color:1,0,0>Restart</color> in five minutes.", "1,1,1");
ChatServer.getInstance().sendServerAlertMessageToServerChat(announcement);
```

The base color and the span both interpret `1,0,0` as normalized red. If you mean byte channels in the parser, use
an unambiguous value such as `#010000` for a red byte of `1`. The separate `ChatText.colorTag("1,0,0")` helper still
interprets a bare integer triplet as bytes.
