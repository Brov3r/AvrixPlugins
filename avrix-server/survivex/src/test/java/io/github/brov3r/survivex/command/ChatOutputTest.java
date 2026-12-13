package io.github.brov3r.survivex.command;

import com.avrix.api.chat.ChatTextParser;
import com.avrix.api.commands.Command;
import com.avrix.api.commands.CommandContext;
import com.avrix.api.commands.CommandManager;
import com.avrix.api.commands.CommandSource;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatOutputTest {

    private static final String BASE = ChatTextParser.DEFAULT_COLOR_TAG;

    @Test
    void rendersReadableMarkupExactlyOnce() {
        assertEquals("<RGB:1,1,1>one <LINE> two", ChatOutput.render("one\ntwo"));

        String colored = ChatOutput.render("<color:#ff0000>red</color>");
        assertEquals("<RGB:1,1,1><PUSHRGB:1,0,0>red<POPRGB>", colored);
        assertEquals(1, count(colored, BASE));

        String existing = ChatOutput.render("<RGB:1,1,1>left <color:#00ff00>right</color>");
        assertEquals(1, count(existing, BASE));
        assertEquals(BASE + "one<LINE>two", ChatOutput.render("one<line>two"));
        assertEquals("", ChatOutput.render(null));
    }

    @Test
    void stripsKnownTagsWithoutTouchingSpacesOrUnknownMarkup() {
        assertEquals("use \n now", ChatOutput.plain("<color:#ff0000>use <LINE> now</color>"));
        assertEquals("keep   three spaces", ChatOutput.plain("<color:red>keep   three spaces</color>"));
        assertEquals("line\r\nbreak\nkept", ChatOutput.plain("line\r\nbreak\nkept"));
        assertEquals("A\nB\nC\nD\nE", ChatOutput.plain("A<LINE>B<br>C<nl>D<newline>E"));
        assertEquals("A\nB", ChatOutput.plain("A<paragraph>B"));
        assertEquals("A\nB", ChatOutput.plain("A<p>B"));
        assertEquals("a b", ChatOutput.plain("a<SPACE>b"));
        assertEquals("a b\n", ChatOutput.plain("< color : #07f >a< SPACE >b< /color >"
                + "< line >< /line >< /SPACE >"));
        assertEquals("x < y", ChatOutput.plain("<color:#ffffff>x < y</color>"));
        assertEquals("", ChatOutput.plain(null));
        assertEquals("", ChatOutput.plain(""));
    }

    @Test
    void removesNativeAndReadableTagsButKeepsUsagePlaceholders() {
        assertEquals("bold red",
                ChatOutput.plain("<BHC:255,0,0>bold</BHC> <PUSHRGB:1,0,0>red<POPRGB>"));
        assertEquals("text",
                ChatOutput.plain("<RGB:1,1,1><SIZE:2><H1><H2><TEXT><CENTRE><LEFT><RIGHT>"
                        + "<INDENT:2><SETX:5><IMAGE:x><IMAGECENTRE:x><VIDEOCENTRE:x>"
                        + "<JOYPAD:a><KEY:b><GHC:1,2,3>text"));
        assertEquals("text",
                ChatOutput.plain("<red>text</red><orange></orange><green></green><good></good>"
                        + "<bad></bad><font:Small></font><align:center></align>"
                        + "<indent:2></indent><x:2></x:2>"));
        assertEquals("text",
                ChatOutput.plain("<image:a><img:b><image-center:c><img-center:d>"
                        + "<imagecentre:e><imgcentre:f><video-center:g><videocentre:h>"
                        + "<joypad:i><pad:j><key:k><keybind:l>text"));
        assertEquals("Hello <player> <name> <x> <text> <unknown>",
                ChatOutput.plain("Hello <player> <name> <x> <text> <unknown>"));
        assertEquals("role set <role> <key> <value>", ChatOutput.plain("role set <role> <key> <value>"));
        assertEquals("<text>", ChatOutput.plain("<text>"));
        assertEquals("", ChatOutput.plain("</text>"));
        assertEquals("<key>", ChatOutput.plain("<key>"));
        assertEquals("", ChatOutput.plain("<key:k>"));
        assertEquals("", ChatOutput.plain("<TEXT>"));
        assertEquals("Weight < 42 kg", ChatOutput.plain("Weight < 42 kg"));
        assertEquals("</unknown>", ChatOutput.plain("</unknown>"));
    }

    @Test
    void preparesTrustedMetadataWithoutAddingTags() {
        assertEquals("one <LINE> two", ChatOutput.metadata("one\\ntwo"));
        assertEquals("Hello <player>", ChatOutput.metadata("Hello <player>"));
        assertEquals("<RGB:1,0,0>red", ChatOutput.metadata("<RGB:1,0,0>red"));
        assertEquals(BASE + "explicit", ChatOutput.metadata("  <rgb:1,1,1>explicit"));
        assertEquals("plain", ChatOutput.metadata(" plain "));
        assertEquals("", ChatOutput.metadata(null));

        String parsed = ChatTextParser.parse("<color:red>red</color>");
        assertTrue(parsed.startsWith(BASE));
        assertEquals(parsed.substring(BASE.length()), ChatOutput.metadata("<color:red>red</color>"));
    }

    @Test
    void normalizesTrustedTemplatesAndSanitizesValues() {
        CommandBook book = book();
        book.root().node("messages", "lines").raw("one\\ntwo {0}");
        assertEquals("one\ntwo \uFF1Cplayer\uFF1E", book.text("lines", "<player>"));

        book.root().node("messages", "hostile").raw("<color:#ff0000>{0}</color>");
        assertEquals("<color:#ff0000>\uFF1CLINE\uFF1E     </color>",
                book.text("hostile", "<LINE>\r\n\t\u2028\u200B"));

        book.root().node("messages", "tag").raw("<color:{0}>x</color>");
        assertEquals("<color:{0}>x</color>", book.text("tag", "red><LINE>"));

        book.root().node("messages", "unmatched").raw("Weight < {0} kg");
        assertEquals("Weight < 42 kg", book.text("unmatched", "42"));

        book.root().node("messages", "title").raw("<red>Alert</red>");
        book.root().node("messages", "outer").raw("<color:#00ff00>{0}</color>");
        String combined = book.text("outer", book.fragment("title"));
        assertEquals("<color:#00ff00><red>Alert</red></color>", combined);
        String rendered = ChatOutput.render(combined);
        assertEquals(1, count(rendered, BASE));
        assertTrue(rendered.contains("<PUSHRGB:1,0,0>Alert<POPRGB>"));
    }

    @Test
    void keepsTrustedSyntaxMarkupThroughInterpolation() {
        Object owner = new Object();
        CommandBook book = new CommandBook(owner, CommentedConfigurationNode.root());
        String usage = "<color:#00ff00>use\\nnow</color>";
        String normalizedUsage = "<color:#00ff00>use\nnow</color>";
        book.add("chattest", null, usage, "", 0, context -> "unused");
        try {
            book.root().node("messages", "syntax").raw("Run {0} now");
            String text = book.text("syntax", book.syntax("chattest"));
            assertEquals("Run " + normalizedUsage + " now", text);
            assertTrue(text.contains("use\nnow"));
            assertFalse(text.contains("\\n"));
            assertEquals("use\nnow",
                    CommandManager.dispatchCommand("chattest help", CommandSource.serverConsole()));
            String rendered = ChatOutput.render(text);
            assertEquals(1, count(rendered, BASE));
            assertTrue(rendered.contains("<PUSHRGB:0,1,0>use <LINE> now<POPRGB>"));
        } finally {
            CommandManager.unregisterAll(owner);
        }
    }

    @Test
    void rendersPlayerRepliesAndStripsTagsForConsoleAndRcon() throws Exception {
        Object owner = new Object();
        CommandBook book = new CommandBook(owner, CommentedConfigurationNode.root());
        String usage = "<color:#00ff00>use <LINE> now</color>";
        book.add("chattest", null, usage, "", 0, context -> "<color:#ff0000>done</color>");
        book.root().node("messages", "player-only").raw("<color:#ff0000>players only</color>");
        try {
            String plainUsage = "use \n now";
            assertEquals(plainUsage,
                    CommandManager.dispatchCommand("chattest help", CommandSource.serverConsole()));
            assertEquals(plainUsage, CommandManager.dispatchCommand("chattest help", CommandSource.rcon()));
            assertEquals("done",
                    CommandManager.dispatchCommand("chattest", CommandSource.serverConsole()));
            assertEquals("done",
                    CommandManager.dispatchCommand("chattest", CommandSource.rcon()));

            Command guarded = CommandManager.getCommands().get("chattest");
            assertNotNull(guarded);
            assertEquals(ChatOutput.render(usage), guarded.execute(client("chattest help", "help")));
            assertEquals(ChatOutput.render("<color:#ff0000>done</color>"), guarded.execute(client("chattest")));

            CommandContext playerOnly = new CommandContext("Tester",
                    new CommandSource(CommandSource.Type.PLAYER, "Tester", null, null, "Client"),
                    null, null, "chattest", new String[0]);
            assertEquals(ChatOutput.render(book.text("player-only")), guarded.execute(playerOnly));
        } finally {
            CommandManager.unregisterAll(owner);
        }
    }

    @Test
    void keepsUsagePlaceholdersForConsole() {
        Object owner = new Object();
        CommandBook book = new CommandBook(owner, CommentedConfigurationNode.root());
        book.add("placetest", null, "give <player> <name> <x> <text>", "", 0, context -> "ok");
        try {
            assertEquals("give <player> <name> <x> <text>",
                    CommandManager.dispatchCommand("placetest help", CommandSource.serverConsole()));
        } finally {
            CommandManager.unregisterAll(owner);
        }
    }

    private static CommandBook book() {
        return new CommandBook(new Object(), CommentedConfigurationNode.root());
    }

    private static CommandContext client(String rawCommand, String... args) {
        CommandSource source = new CommandSource(CommandSource.Type.CLIENT, "Tester", null, null, "Client");
        return new CommandContext("Tester", source, null, null, rawCommand, args);
    }

    private static int count(String text, String fragment) {
        int count = 0;
        int index = text.indexOf(fragment);
        while (index >= 0) {
            count++;
            index = text.indexOf(fragment, index + fragment.length());
        }
        return count;
    }
}
