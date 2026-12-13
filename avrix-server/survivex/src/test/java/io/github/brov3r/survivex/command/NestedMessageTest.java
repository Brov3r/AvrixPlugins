package io.github.brov3r.survivex.command;

import com.avrix.api.chat.ChatTextParser;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NestedMessageTest {

    private static final String BASE = ChatTextParser.DEFAULT_COLOR_TAG;

    @Test
    void keepsNestedColorMarkupButEscapesAttackerArgument() {
        CommandBook book = new CommandBook(new Object(), CommentedConfigurationNode.root());
        book.root().node("messages", "outer").raw("<color:#00ff00>{0}</color>");
        book.root().node("messages", "inner").raw("<color:#ff0000>{0}</color>");

        String combined = book.text("outer",
                book.fragment("inner", "<LINE>\r\n<red>evil</red>"));

        assertEquals("<color:#00ff00><color:#ff0000>\uFF1CLINE\uFF1E  \uFF1Cred\uFF1Eevil"
                + "\uFF1C/red\uFF1E</color></color>", combined);
        assertFalse(combined.contains("<red>"));
        assertFalse(combined.contains("</red>"));

        String rendered = ChatTextParser.parse(combined);
        assertEquals(1, count(rendered, BASE));
        assertTrue(rendered.contains("<PUSHRGB:0,1,0>"));
        assertTrue(rendered.contains("<PUSHRGB:1,0,0>"));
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
