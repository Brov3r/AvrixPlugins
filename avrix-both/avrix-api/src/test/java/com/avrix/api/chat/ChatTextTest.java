package com.avrix.api.chat;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import zombie.core.Color;
import zombie.core.Colors;

import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChatTextTest {

    @Nested
    class ColorTagParsingTests {

        @Test
        void resolvesNativeGameColorNames() {
            assertThat(ChatText.colorTag("red")).contains("<RGB:1,0,0>");
            assertThat(ChatText.colorTag("GREEN")).contains("<RGB:0,0.502,0>");
            assertThat(ChatText.colorTag("gold")).contains("<RGB:1,0.843,0>");
            assertThat(ChatText.colorTag("LightBlue")).contains("<RGB:0.678,0.847,0.902>");
        }

        @Test
        void resolvesEveryRegisteredGameColorName() {
            for (String name : Colors.GetColorNames()) {
                assertThat(ChatText.colorTag(name)).as("color %s", name).isPresent();
            }
        }

        @Test
        void resolvesNamedColorsUnderTurkishLocale() {
            Locale previous = Locale.getDefault();
            try {
                Locale.setDefault(Locale.of("tr", "TR"));
                assertThat(ChatText.colorTag("LightBlue")).contains("<RGB:0.678,0.847,0.902>");
                assertThat(ChatText.colorTag("WHITE")).contains("<RGB:1,1,1>");
            } finally {
                Locale.setDefault(previous);
            }
        }

        @Test
        void resolvesHexColors() {
            assertThat(ChatText.colorTag("#FF0000")).contains("<RGB:1,0,0>");
            assertThat(ChatText.colorTag("#0f0")).contains("<RGB:0,1,0>");
            assertThat(ChatText.colorTag("#FF8000")).contains("<RGB:1,0.502,0>");
            assertThat(ChatText.colorTag("#ffffff")).contains("<RGB:1,1,1>");
        }

        @Test
        void resolvesByteChannelsLikeNativeChat() {
            assertThat(ChatText.colorTag("255,128,0")).contains("<RGB:1,0.502,0>");
            assertThat(ChatText.colorTag("1,0,0")).contains("<RGB:0.004,0,0>");
            assertThat(ChatText.colorTag(" 255 , 0 , 0 ")).contains("<RGB:1,0,0>");
            assertThat(ChatText.colorTag("0,0,0")).contains("<RGB:0,0,0>");
            assertThat(ChatText.colorTag("255,255,255")).contains("<RGB:1,1,1>");
        }

        @Test
        void resolvesFloatChannels() {
            assertThat(ChatText.colorTag("1,0.5,0")).contains("<RGB:1,0.5,0>");
            assertThat(ChatText.colorTag("0.0, 0.25, 1.0")).contains("<RGB:0,0.25,1>");
            assertThat(ChatText.colorTag("1.0,0.0,0.0")).contains("<RGB:1,0,0>");
        }

        @Test
        void normalizesExistingRgbTags() {
            assertThat(ChatText.colorTag("<RGB:1,0.5,0>")).contains("<RGB:1,0.5,0>");
            assertThat(ChatText.colorTag("RGB:1,0.5,0>")).contains("<RGB:1,0.5,0>");
        }

        @Test
        void rejectsBlankMalformedAndOutOfRangeValues() {
            assertThat(ChatText.colorTag((String) null)).isEmpty();
            assertThat(ChatText.colorTag(" ")).isEmpty();
            assertThat(ChatText.colorTag("#GGGGGG")).isEmpty();
            assertThat(ChatText.colorTag("#12345")).isEmpty();
            assertThat(ChatText.colorTag("not-a-color")).isEmpty();
            assertThat(ChatText.colorTag("1,2")).isEmpty();
            assertThat(ChatText.colorTag("300,0,0")).isEmpty();
            assertThat(ChatText.colorTag("1,0,-1")).isEmpty();
            assertThat(ChatText.colorTag("1.1,0,0")).isEmpty();
            assertThat(ChatText.colorTag("<RGB:255,0,0>")).isEmpty();
        }
    }

    @Nested
    class ColorHelperTests {

        @Test
        void buildsTagsFromColorObjectsAndChannels() {
            assertThat(ChatText.colorTag(new Color(0, 128, 255, 255))).isEqualTo("<RGB:0,0.502,1>");
            assertThat(ChatText.colorTag(255, 128, 0)).isEqualTo("<RGB:1,0.502,0>");
            assertThat(ChatText.colorTag(1.0f, 0.5f, 0.0f)).isEqualTo("<RGB:1,0.5,0>");
        }

        @Test
        void validatesColorObjectAndChannels() {
            assertThatThrownBy(() -> ChatText.colorTag((Color) null))
                    .isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> ChatText.colorTag(256, 0, 0))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> ChatText.colorTag(-1, 0, 0))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> ChatText.colorTag(1.1f, 0.0f, 0.0f))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> ChatText.colorTag(Float.NaN, 0.0f, 0.0f))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void createsScopedColorTags() {
            assertThat(ChatText.pushColorTag("red")).contains("<PUSHRGB:1,0,0>");
            assertThat(ChatText.pushColorTag(new Color(0, 128, 255, 255)))
                    .isEqualTo("<PUSHRGB:0,0.502,1>");
            assertThat(ChatText.popColorTag()).isEqualTo("<POPRGB>");
            assertThat(ChatText.pushColorTag("bad")).isEmpty();
            assertThatThrownBy(() -> ChatText.pushColorTag((Color) null))
                    .isInstanceOf(NullPointerException.class);
        }

        @Test
        void colorizesTextAndLeavesInvalidColorsUntouched() {
            assertThat(ChatText.colorize("Hello", "red")).isEqualTo("<RGB:1,0,0> Hello");
            assertThat(ChatText.colorize("", "red")).isEqualTo("<RGB:1,0,0>");
            assertThat(ChatText.colorize("Hello", "bad")).isEqualTo("Hello");
            assertThat(ChatText.colorize(null, "red")).isEqualTo("<RGB:1,0,0>");
            assertThat(ChatText.colorize("Hello", new Color(1.0f, 0.0f, 0.0f, 1.0f)))
                    .isEqualTo("<RGB:1,0,0> Hello");
        }

        @Test
        void reportsWhetherAValueIsAColor() {
            assertThat(ChatText.isColor("red")).isTrue();
            assertThat(ChatText.isColor("#FF0000")).isTrue();
            assertThat(ChatText.isColor("255,0,0")).isTrue();
            assertThat(ChatText.isColor("1,2")).isFalse();
            assertThat(ChatText.isColor(null)).isFalse();
        }
    }

    @Nested
    class NativeMarkupTests {

        @Test
        void parsesNativeChatColorMarkup() {
            assertThat(ChatText.parseChatMarkup("*red*Danger"))
                    .isEqualTo(" <RGB:1.0,0.0,0.0>Danger");
            assertThat(ChatText.parseChatMarkup("*255,0,0*Danger"))
                    .isEqualTo(" <RGB:1.0,0.0,0.0>Danger");
        }

        @Test
        void preservesUnknownAndUnclosedNativeMarkup() {
            assertThat(ChatText.parseChatMarkup("*unknown*token")).isEqualTo("*unknown*token");
            assertThat(ChatText.parseChatMarkup("*red")).isEqualTo("*red");
            assertThat(ChatText.parseChatMarkup("plain text")).isEqualTo("plain text");
            assertThat(ChatText.parseChatMarkup(null)).isEmpty();
        }

        @Test
        void parsesNativeChatBubbleMarkup() {
            assertThat(ChatText.parseChatBubbleMarkup("*red*Danger"))
                    .isEqualTo("[col=255,0,0]Danger");
            assertThat(ChatText.parseChatBubbleMarkup("*255,128,0*Danger"))
                    .isEqualTo("[col=255,128,0]Danger");
            assertThat(ChatText.parseChatBubbleMarkup("*unknown*token")).isEqualTo("*unknown*token");
            assertThat(ChatText.parseChatBubbleMarkup(null)).isEmpty();
        }

        @Test
        void convertsLegacySpaceSymbolsInsideMarkup() {
            assertThat(ChatText.parseChatMarkup("a" + ChatText.SPACE_SYMBOL + "b"))
                    .isEqualTo("a<SPACE>b");
        }
    }

    @Nested
    class SpaceSymbolTests {

        @Test
        void replacesEveryLegacySpaceSymbol() {
            assertThat(ChatText.parseSpaceSymbols("a" + ChatText.SPACE_SYMBOL
                    + "b" + ChatText.SPACE_SYMBOL + "c"))
                    .isEqualTo("a<SPACE>b<SPACE>c");
            assertThat(ChatText.parseSpaceSymbols(ChatText.SPACE_SYMBOL))
                    .isEqualTo("<SPACE>");
            assertThat(ChatText.parseSpaceSymbols("plain")).isEqualTo("plain");
            assertThat(ChatText.parseSpaceSymbols(null)).isEmpty();
        }

        @Test
        void appendsLegacySpaceSymbolAsNativeSpaceTag() {
            assertThat(new ChatText().append("a" + ChatText.SPACE_SYMBOL + "b").build())
                    .isEqualTo("a<SPACE>b");
            assertThat(new ChatText().append(ChatText.SPACE_SYMBOL + "<x>" + ChatText.SPACE_SYMBOL).build())
                    .isEqualTo("<SPACE>&lt;x&gt;<SPACE>");
        }

        @Test
        void emitsTheNativeSpaceTag() {
            assertThat(new ChatText().space().build()).isEqualTo("<SPACE>");
        }
    }

    @Nested
    class AppendAndRawTests {

        @Test
        void escapesPlainTextAngleBrackets() {
            assertThat(new ChatText().append("a < b > c").build())
                    .isEqualTo("a &lt; b &gt; c");
            assertThat(new ChatText().append("<PLAYER>").build())
                    .isEqualTo("&lt;PLAYER&gt;");
        }

        @Test
        void appendsNullAsNothing() {
            assertThat(new ChatText().append(null).build()).isEmpty();
            assertThat(new ChatText().raw(null).build()).isEmpty();
            assertThat(new ChatText().markup(null).build()).isEmpty();
        }

        @Test
        void keepsRawRichTextUntouched() {
            assertThat(new ChatText().raw("<RGB:1,0,0>Danger").build())
                    .isEqualTo("<RGB:1,0,0>Danger");
        }

        @Test
        void appendsParsedNativeMarkup() {
            assertThat(new ChatText().markup("*red*Danger").build())
                    .isEqualTo(" <RGB:1.0,0.0,0.0>Danger");
        }
    }

    @Nested
    class StructureTests {

        @Test
        void emitsLineParagraphAndSpaceTags() {
            assertThat(new ChatText().line().paragraph().space().build())
                    .isEqualTo("<LINE><BR><SPACE>");
        }

        @Test
        void supportsFluentChaining() {
            assertThat(new ChatText().red().append("Danger").line().green().append("Safe").build())
                    .isEqualTo("<RED>Danger<LINE><GREEN>Safe");
        }
    }

    @Nested
    class HeadingTests {

        @Test
        void emitsHeadingAndTextStyleTags() {
            assertThat(new ChatText().heading1().build()).isEqualTo("<H1>");
            assertThat(new ChatText().heading2().build()).isEqualTo("<H2>");
            assertThat(new ChatText().textStyle().build()).isEqualTo("<TEXT>");
        }
    }

    @Nested
    class AlignmentTests {

        @Test
        void emitsAlignmentTags() {
            assertThat(new ChatText().center().build()).isEqualTo("<CENTRE>");
            assertThat(new ChatText().left().build()).isEqualTo("<LEFT>");
            assertThat(new ChatText().right().build()).isEqualTo("<RIGHT>");
        }
    }

    @Nested
    class SizeTests {

        @Test
        void emitsEveryNativeFontSize() {
            Map<ChatText.TextSize, String> expected = Map.of(
                    ChatText.TextSize.SMALL, "<SIZE:small>",
                    ChatText.TextSize.MEDIUM, "<SIZE:medium>",
                    ChatText.TextSize.LARGE, "<SIZE:large>",
                    ChatText.TextSize.INTRO, "<SIZE:intro>",
                    ChatText.TextSize.CREDITS1, "<SIZE:credits1>",
                    ChatText.TextSize.CREDITS2, "<SIZE:credits2>"
            );

            assertThat(ChatText.TextSize.values()).hasSize(expected.size());
            for (ChatText.TextSize size : ChatText.TextSize.values()) {
                assertThat(new ChatText().size(size).build()).isEqualTo(expected.get(size));
                assertThat(expected.get(size)).contains(size.value());
            }
        }

        @Test
        void rejectsNullSize() {
            assertThatThrownBy(() -> new ChatText().size(null))
                    .isInstanceOf(NullPointerException.class);
        }
    }

    @Nested
    class ColorBuilderTests {

        @Test
        void setsDirectColor() {
            assertThat(new ChatText().color("red").append("Danger").build())
                    .isEqualTo("<RGB:1,0,0>Danger");
            assertThat(new ChatText().color("bad").append("Danger").build())
                    .isEqualTo("Danger");
        }

        @Test
        void pushesAndPopsScopedColors() {
            assertThat(new ChatText().pushColor("red").append("A").popColor().build())
                    .isEqualTo("<PUSHRGB:1,0,0>A<POPRGB>");
            assertThat(new ChatText().pushColor(new Color(0.0f, 0.0f, 1.0f, 1.0f)).build())
                    .isEqualTo("<PUSHRGB:0,0,1>");
            assertThat(new ChatText().popColor().build()).isEqualTo("<POPRGB>");
        }

        @Test
        void appendsColoredText() {
            assertThat(new ChatText().appendColored("Hello", "blue").build())
                    .isEqualTo("<PUSHRGB:0,0,1>Hello<POPRGB>");
            assertThat(new ChatText().appendColored("Hello", "bad").build())
                    .isEqualTo("Hello");
        }

        @Test
        void ignoresInvalidScopedColor() {
            assertThat(new ChatText().pushColor("bad").append("A").build())
                    .isEqualTo("A");
        }
    }

    @Nested
    class HighlightTests {

        @Test
        void emitsHighlightAndNamedColorTags() {
            assertThat(new ChatText().goodHighlight().build()).isEqualTo("<GHC>");
            assertThat(new ChatText().badHighlight().build()).isEqualTo("<BHC>");
            assertThat(new ChatText().red().build()).isEqualTo("<RED>");
            assertThat(new ChatText().orange().build()).isEqualTo("<ORANGE>");
            assertThat(new ChatText().green().build()).isEqualTo("<GREEN>");
        }
    }

    @Nested
    class IndentAndPositionTests {

        @Test
        void emitsIndentAndSetXTags() {
            assertThat(new ChatText().indent(20).build()).isEqualTo("<INDENT:20>");
            assertThat(new ChatText().indent(0).build()).isEqualTo("<INDENT:0>");
            assertThat(new ChatText().setX(40).build()).isEqualTo("<SETX:40>");
            assertThat(new ChatText().setX(0).build()).isEqualTo("<SETX:0>");
        }

        @Test
        void rejectsNegativeIndentAndPosition() {
            assertThatThrownBy(() -> new ChatText().indent(-1))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new ChatText().setX(-1))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    class ImageTests {

        @Test
        void emitsNativeImageTags() {
            assertThat(new ChatText().image("Icon_music_notes").build())
                    .isEqualTo("<IMAGE:Icon_music_notes>");
            assertThat(new ChatText().image("Icon_music_notes", 24, 16).build())
                    .isEqualTo("<IMAGE:Icon_music_notes,24,16>");
            assertThat(new ChatText().centeredImage("Icon_music_notes").build())
                    .isEqualTo("<IMAGECENTRE:Icon_music_notes>");
            assertThat(new ChatText().centeredImage("Icon_music_notes", 24, 16).build())
                    .isEqualTo("<IMAGECENTRE:Icon_music_notes,24,16>");
        }

        @Test
        void rejectsInvalidImageInput() {
            assertThatThrownBy(() -> new ChatText().image(null))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new ChatText().image(" "))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new ChatText().image("bad>texture"))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new ChatText().image("texture", -1, 10))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new ChatText().centeredImage("texture", 10, -1))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    class VideoTests {

        @Test
        void emitsCenteredVideoTags() {
            assertThat(new ChatText().centeredVideo("intro", 384, 216).build())
                    .isEqualTo("<VIDEOCENTRE:intro,384,216>");
            assertThat(new ChatText().centeredVideo("intro", 384, 216, 640, 360).build())
                    .isEqualTo("<VIDEOCENTRE:intro,384,216,640,360>");
        }

        @Test
        void rejectsInvalidVideoInput() {
            assertThatThrownBy(() -> new ChatText().centeredVideo("", 10, 10))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new ChatText().centeredVideo("bad<video", 10, 10))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new ChatText().centeredVideo("video", -1, 10))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new ChatText().centeredVideo("video", 10, 10, -1, 10))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    class JoypadTests {

        @Test
        void emitsJoypadTags() {
            assertThat(new ChatText().joypad("A").build()).isEqualTo("<JOYPAD:A>");
            assertThat(new ChatText().joypad("A", 32, 32).build())
                    .isEqualTo("<JOYPAD:A,32,32>");
        }

        @Test
        void rejectsInvalidJoypadInput() {
            assertThatThrownBy(() -> new ChatText().joypad(null))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new ChatText().joypad("A>b"))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new ChatText().joypad("A", -1, 10))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    class KeybindTests {

        @Test
        void emitsKeyBindingTag() {
            assertThat(new ChatText().keybind("ToggleChat").build())
                    .isEqualTo("<KEY:ToggleChat>");
        }

        @Test
        void rejectsInvalidKeyBinding() {
            assertThatThrownBy(() -> new ChatText().keybind(""))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new ChatText().keybind("bad>binding"))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    class BuilderTests {

        @Test
        void createsIndependentBuilders() {
            ChatText first = ChatText.builder();
            ChatText second = ChatText.builder();

            first.append("one");
            second.append("two");

            assertThat(first.build()).isEqualTo("one");
            assertThat(second.build()).isEqualTo("two");
            assertThat(ChatText.builder().build()).isEmpty();
        }

        @Test
        void toStringReturnsBuiltText() {
            ChatText text = new ChatText().append("Hello");

            assertThat(text.toString()).isEqualTo(text.build()).isEqualTo("Hello");
        }
    }
}
