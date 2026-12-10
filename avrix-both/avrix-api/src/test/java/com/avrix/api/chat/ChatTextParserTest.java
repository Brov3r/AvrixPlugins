package com.avrix.api.chat;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ChatTextParserTest {
    private static final String WHITE = ChatTextParser.DEFAULT_COLOR_TAG;

    @Nested
    class BaseColorTests {

        @Test
        void exposesTheWhiteDefaultTag() {
            assertThat(ChatTextParser.DEFAULT_COLOR_TAG).isEqualTo("<RGB:1,1,1>");
        }

        @Test
        void usesWhiteWhenNoBaseColorIsSet() {
            assertThat(ChatTextParser.parse("text")).isEqualTo(WHITE + "text");
            assertThat(ChatTextParser.parse("text", "")).isEqualTo(WHITE + "text");
            assertThat(ChatTextParser.parse("text", (String) null)).isEqualTo(WHITE + "text");
            assertThat(ChatTextParser.parse("text", "invalid-color")).isEqualTo(WHITE + "text");
        }

        @Test
        void doesNotAddABaseTagToAnEmptyResult() {
            assertThat(ChatTextParser.parse("", "#00FF00")).isEmpty();
            assertThat(ChatTextParser.parse("   ", "#00FF00")).isEmpty();
        }

        @Test
        void acceptsACustomBaseColor() {
            assertThat(ChatTextParser.parse("text", "#55FF55"))
                    .isEqualTo("<RGB:0.333,1,0.333>text");
            assertThat(ChatTextParser.parse("<color:red>A</color>", "#00FF00"))
                    .isEqualTo("<RGB:0,1,0><PUSHRGB:1,0,0>A<POPRGB>");
        }

        @Test
        void doesNotAddABaseTagBeforeAnExplicitNativeRgbTag() {
            assertThat(ChatTextParser.parse("<RGB:1,0,0>X")).isEqualTo("<RGB:1,0,0>X");
            assertThat(ChatTextParser.parse("<RGB:1,0,0>X", "#00FF00")).isEqualTo("<RGB:1,0,0>X");
        }

        @Test
        void doesNotAddABaseTagWhenColorsAreDisabled() {
            assertThat(ChatTextParser.parse("text", false)).isEqualTo("text");
            assertThat(ChatTextParser.parse("text", false, "#55FF55")).isEqualTo("text");
        }
    }

    @Nested
    class ColorSpanTests {

        @Test
        void convertsScopedColorsAndRestoresThePreviousColor() {
            assertThat(ChatTextParser.parse("<color:#FF0000>Alice</color> joined"))
                    .isEqualTo(WHITE + "<PUSHRGB:1,0,0>Alice<POPRGB><SPACE>joined");
            assertThat(ChatTextParser.parse("<COLOR:#FF0000>Alice</COLOR> joined"))
                    .isEqualTo(WHITE + "<PUSHRGB:1,0,0>Alice<POPRGB><SPACE>joined");
        }

        @Test
        void supportsNestedColorSpans() {
            assertThat(ChatTextParser.parse(
                    "<color:red>red <color:blue>blue</color> red</color> tail"))
                    .isEqualTo(WHITE
                            + "<PUSHRGB:1,0,0>red<SPACE><PUSHRGB:0,0,1>blue<POPRGB><SPACE>red"
                            + "<POPRGB><SPACE>tail");
        }

        @Test
        void acceptsEveryColorValueSupportedByChatText() {
            assertThat(ChatTextParser.parse("<color:red>X</color>"))
                    .isEqualTo(WHITE + "<PUSHRGB:1,0,0>X<POPRGB>");
            assertThat(ChatTextParser.parse("<color:#FF8000>X</color>"))
                    .isEqualTo(WHITE + "<PUSHRGB:1,0.502,0>X<POPRGB>");
            assertThat(ChatTextParser.parse("<color:255,128,0>X</color>"))
                    .isEqualTo(WHITE + "<PUSHRGB:1,0.502,0>X<POPRGB>");
            assertThat(ChatTextParser.parse("<color:1,0.5,0>X</color>"))
                    .isEqualTo(WHITE + "<PUSHRGB:1,0.5,0>X<POPRGB>");
            assertThat(ChatTextParser.parse("<color:1,0,0>X</color>"))
                    .isEqualTo(WHITE + "<PUSHRGB:1,0,0>X<POPRGB>");
            assertThat(ChatTextParser.parse("<color:0.5,0,0>X</color>"))
                    .isEqualTo(WHITE + "<PUSHRGB:0.5,0,0>X<POPRGB>");
        }

        @Test
        void removesInvalidAndUnmatchedColorMarkers() {
            assertThat(ChatTextParser.parse("<color:nope>plain</color>")).isEqualTo(WHITE + "plain");
            assertThat(ChatTextParser.parse("<color:>plain</color>")).isEqualTo(WHITE + "plain");
            assertThat(ChatTextParser.parse("plain</color>")).isEqualTo(WHITE + "plain");
            assertThat(ChatTextParser.parse("plain</red>")).isEqualTo(WHITE + "plain");
        }

        @Test
        void supportsSiblingColorSpans() {
            assertThat(ChatTextParser.parse("<color:red>A</color><color:blue>B</color>"))
                    .isEqualTo(WHITE + "<PUSHRGB:1,0,0>A<POPRGB><PUSHRGB:0,0,1>B<POPRGB>");
        }

        @Test
        void leavesUnclosedColorSpansActive() {
            assertThat(ChatTextParser.parse("<color:gold>golden"))
                    .isEqualTo(WHITE + "<PUSHRGB:1,0.843,0>golden");
            assertThat(ChatTextParser.parse("<red>red"))
                    .isEqualTo(WHITE + "<PUSHRGB:1,0,0>red");
        }
    }

    @Nested
    class NamedColorTests {

        @Test
        void convertsNamedColorAliasesIntoScopedColors() {
            assertThat(ChatTextParser.parse("<red>X</red>"))
                    .isEqualTo(WHITE + "<PUSHRGB:1,0,0>X<POPRGB>");
            assertThat(ChatTextParser.parse("<orange>X</orange>"))
                    .isEqualTo(WHITE + "<PUSHRGB:1,0.647,0>X<POPRGB>");
            assertThat(ChatTextParser.parse("<green>X</green>"))
                    .isEqualTo(WHITE + "<PUSHRGB:0,0.502,0>X<POPRGB>");
        }

        @Test
        void convertsHighlightAliases() {
            assertThat(ChatTextParser.parse("<good>X</good>")).isEqualTo(WHITE + "<GHC>X");
            assertThat(ChatTextParser.parse("<bad>X</bad>")).isEqualTo(WHITE + "<BHC>X");
            assertThat(ChatTextParser.parse("<ghc>X<bhc>Y")).isEqualTo(WHITE + "<GHC>X<BHC>Y");
        }
    }

    @Nested
    class StructureTests {

        @Test
        void convertsLineParagraphAndSpaceAliases() {
            assertThat(ChatTextParser.parse("<line><newline><nl><br><paragraph><p><space>"))
                    .isEqualTo(WHITE + "<LINE><LINE><LINE><LINE><BR><BR><SPACE>");
            assertThat(ChatTextParser.parse("<br>")).isEqualTo(WHITE + "<LINE>");
            assertThat(ChatTextParser.parse("<paragraph>")).isEqualTo(WHITE + "<BR>");
        }

        @Test
        void convertsNativeStructureTags() {
            assertThat(ChatTextParser.parse("<LINE><BR><SPACE>"))
                    .isEqualTo(WHITE + "<LINE><BR><SPACE>");
            assertThat(ChatTextParser.parse("<BR>")).isEqualTo(WHITE + "<BR>");
        }

        @Test
        void convertsRealNewlines() {
            assertThat(ChatTextParser.parse("one\ntwo")).isEqualTo(WHITE + "one <LINE> two");
            assertThat(ChatTextParser.parse("one\r\ntwo")).isEqualTo(WHITE + "one <LINE> two");
            assertThat(ChatTextParser.parse("one\rtwo")).isEqualTo(WHITE + "one <LINE> two");
        }
    }

    @Nested
    class InlineSpacingTests {

        @Test
        void preservesSpacesAdjacentToColorTags() {
            assertThat(ChatTextParser.parse("<color:red>Alice</color> joined"))
                    .isEqualTo(WHITE + "<PUSHRGB:1,0,0>Alice<POPRGB><SPACE>joined");
            assertThat(ChatTextParser.parse("Alice <color:red>Bob</color>"))
                    .isEqualTo(WHITE + "Alice<SPACE><PUSHRGB:1,0,0>Bob<POPRGB>");
            assertThat(ChatTextParser.parse("<color:red>Alice </color>joined"))
                    .isEqualTo(WHITE + "<PUSHRGB:1,0,0>Alice<SPACE><POPRGB>joined");
        }

        @Test
        void preservesSpacesAdjacentToNativeRgbTags() {
            assertThat(ChatTextParser.parse("<RGB:1,0,0> Alice"))
                    .isEqualTo("<RGB:1,0,0><SPACE>Alice");
            assertThat(ChatTextParser.parse("Alice <RGB:1,0,0>Bob"))
                    .isEqualTo(WHITE + "Alice<SPACE><RGB:1,0,0>Bob");
        }

        @Test
        void collapsesWhitespaceRunsNextToInlineTags() {
            assertThat(ChatTextParser.parse("<color:red>A</color>   joined"))
                    .isEqualTo(WHITE + "<PUSHRGB:1,0,0>A<POPRGB><SPACE>joined");
        }

        @Test
        void leavesSpacesAroundStructuralAndUnknownTagsUntouched() {
            assertThat(ChatTextParser.parse("one <LINE> two"))
                    .isEqualTo(WHITE + "one <LINE> two");
            assertThat(ChatTextParser.parse("left <space> right"))
                    .isEqualTo(WHITE + "left <SPACE> right");
            assertThat(ChatTextParser.parse("<unknown> joined"))
                    .isEqualTo(WHITE + "<unknown> joined");
        }
    }

    @Nested
    class SpaceTests {

        @Test
        void convertsTheLegacyUnicodeSpaceSymbol() {
            assertThat(ChatTextParser.parse("left" + ChatText.SPACE_SYMBOL + "right"))
                    .isEqualTo(WHITE + "left<SPACE>right");
            assertThat(ChatTextParser.parse(ChatText.SPACE_SYMBOL + ChatText.SPACE_SYMBOL))
                    .isEqualTo(WHITE + "<SPACE><SPACE>");
        }

        @Test
        void convertsTheSpaceTagCaseInsensitively() {
            assertThat(ChatTextParser.parse("<space>")).isEqualTo(WHITE + "<SPACE>");
            assertThat(ChatTextParser.parse("<SPACE>")).isEqualTo(WHITE + "<SPACE>");
        }
    }

    @Nested
    class SizeTests {

        @Test
        void convertsEverySupportedFontSize() {
            Map<String, String> expected = Map.of(
                    "small", "<SIZE:small>",
                    "medium", "<SIZE:medium>",
                    "large", "<SIZE:large>",
                    "intro", "<SIZE:intro>",
                    "credits1", "<SIZE:credits1>",
                    "credits2", "<SIZE:credits2>"
            );

            expected.forEach((value, tag) ->
                    assertThat(ChatTextParser.parse("<size:" + value + ">"))
                            .isEqualTo(WHITE + tag));
        }

        @Test
        void supportsFontAliasAndCaseInsensitiveValues() {
            assertThat(ChatTextParser.parse("<font:large>")).isEqualTo(WHITE + "<SIZE:large>");
            assertThat(ChatTextParser.parse("<SIZE:LARGE>")).isEqualTo(WHITE + "<SIZE:large>");
        }

        @Test
        void removesInvalidAndClosingSizeTags() {
            assertThat(ChatTextParser.parse("<size:huge>")).isEmpty();
            assertThat(ChatTextParser.parse("<size:>")).isEmpty();
            assertThat(ChatTextParser.parse("</size>")).isEmpty();
        }
    }

    @Nested
    class StyleTests {

        @Test
        void convertsHeadingAndTextAliases() {
            assertThat(ChatTextParser.parse("<h1><h2><text>"))
                    .isEqualTo(WHITE + "<H1><H2><TEXT>");
        }

        @Test
        void convertsAlignmentAliases() {
            assertThat(ChatTextParser.parse("<center><centre><left><right>"))
                    .isEqualTo(WHITE + "<CENTRE><CENTRE><LEFT><RIGHT>");
            assertThat(ChatTextParser.parse("<align:center><align:left><align:right>"))
                    .isEqualTo(WHITE + "<CENTRE><LEFT><RIGHT>");
            assertThat(ChatTextParser.parse("<align:centre>")).isEqualTo(WHITE + "<CENTRE>");
            assertThat(ChatTextParser.parse("<align:CENTER>")).isEqualTo(WHITE + "<CENTRE>");
        }

        @Test
        void removesInvalidAndClosingStyleTags() {
            assertThat(ChatTextParser.parse("<align:middle>")).isEmpty();
            assertThat(ChatTextParser.parse("</h1></center>")).isEmpty();
        }

        @Test
        void acceptsNativeStyleTags() {
            assertThat(ChatTextParser.parse("<H1><H2><TEXT><CENTRE><LEFT><RIGHT>"))
                    .isEqualTo(WHITE + "<H1><H2><TEXT><CENTRE><LEFT><RIGHT>");
        }
    }

    @Nested
    class IndentAndPositionTests {

        @Test
        void convertsIndentAndPositionAliases() {
            assertThat(ChatTextParser.parse("<indent:20><x:40><setx:0>"))
                    .isEqualTo(WHITE + "<INDENT:20><SETX:40><SETX:0>");
            assertThat(ChatTextParser.parse("<INDENT:20><SETX:40>"))
                    .isEqualTo(WHITE + "<INDENT:20><SETX:40>");
        }

        @Test
        void acceptsZeroIndentAndPosition() {
            assertThat(ChatTextParser.parse("<indent:0><x:0>"))
                    .isEqualTo(WHITE + "<INDENT:0><SETX:0>");
        }

        @Test
        void removesInvalidIndentAndPositionTags() {
            assertThat(ChatTextParser.parse("<indent:-1><indent:abc><x:><x:-1>")).isEmpty();
            assertThat(ChatTextParser.parse("<indent:2147483648><x:2147483648>")).isEmpty();
        }
    }

    @Nested
    class ImageTests {

        @Test
        void convertsImageAliases() {
            assertThat(ChatTextParser.parse("<image:Icon_music_notes>"))
                    .isEqualTo(WHITE + "<IMAGE:Icon_music_notes>");
            assertThat(ChatTextParser.parse("<img:Icon_music_notes,24,16>"))
                    .isEqualTo(WHITE + "<IMAGE:Icon_music_notes,24,16>");
            assertThat(ChatTextParser.parse("<image-center:Icon_music_notes>"))
                    .isEqualTo(WHITE + "<IMAGECENTRE:Icon_music_notes>");
            assertThat(ChatTextParser.parse("<img-center:Icon_music_notes,24,16>"))
                    .isEqualTo(WHITE + "<IMAGECENTRE:Icon_music_notes,24,16>");
        }

        @Test
        void convertsVideoJoypadAndKeyAliases() {
            assertThat(ChatTextParser.parse("<video-center:intro,384,216>"))
                    .isEqualTo(WHITE + "<VIDEOCENTRE:intro,384,216>");
            assertThat(ChatTextParser.parse("<joypad:A>")).isEqualTo(WHITE + "<JOYPAD:A>");
            assertThat(ChatTextParser.parse("<pad:A,32,32>")).isEqualTo(WHITE + "<JOYPAD:A,32,32>");
            assertThat(ChatTextParser.parse("<key:ToggleChat>")).isEqualTo(WHITE + "<KEY:ToggleChat>");
            assertThat(ChatTextParser.parse("<keybind:ToggleChat>"))
                    .isEqualTo(WHITE + "<KEY:ToggleChat>");
        }

        @Test
        void acceptsNativeMediaAndKeyTags() {
            assertThat(ChatTextParser.parse(
                    "<IMAGE:tex><IMAGECENTRE:tex><VIDEOCENTRE:intro,384,216><JOYPAD:A><KEY:ToggleChat>"))
                    .isEqualTo(WHITE
                            + "<IMAGE:tex><IMAGECENTRE:tex><VIDEOCENTRE:intro,384,216>"
                            + "<JOYPAD:A><KEY:ToggleChat>");
        }

        @Test
        void removesEmptyMediaAndKeyTags() {
            assertThat(ChatTextParser.parse("<image:><key:><joypad:>")).isEmpty();
            assertThat(ChatTextParser.parse("<image-center:><video-center:>")).isEmpty();
        }
    }

    @Nested
    class NativeTagTests {

        @Test
        void preservesAndNormalizesNativeRgbTags() {
            assertThat(ChatTextParser.parse("<RGB:1,0.5,0>X")).isEqualTo("<RGB:1,0.5,0>X");
            assertThat(ChatTextParser.parse("<rgb:255,0,0>X")).isEqualTo("<RGB:1,0,0>X");
            assertThat(ChatTextParser.parse("<rgb:red>X")).isEqualTo("<RGB:1,0,0>X");
            assertThat(ChatTextParser.parse("<rgb:#FF0000>X")).isEqualTo("<RGB:1,0,0>X");
        }

        @Test
        void preservesAndNormalizesNativePushAndPopTags() {
            assertThat(ChatTextParser.parse("<pushrgb:1,0.5,0>X<poprgb>"))
                    .isEqualTo(WHITE + "<PUSHRGB:1,0.5,0>X<POPRGB>");
            assertThat(ChatTextParser.parse("<PUSHRGB:255,0,0>X"))
                    .isEqualTo(WHITE + "<PUSHRGB:1,0,0>X");
            assertThat(ChatTextParser.parse("<POPRGB>")).isEqualTo(WHITE + "<POPRGB>");
        }

        @Test
        void convertsNativeColorAliases() {
            assertThat(ChatTextParser.parse("<RED>X</RED>"))
                    .isEqualTo(WHITE + "<PUSHRGB:1,0,0>X<POPRGB>");
            assertThat(ChatTextParser.parse("<ORANGE>X</ORANGE><GREEN>Y</GREEN>"))
                    .isEqualTo(WHITE + "<PUSHRGB:1,0.647,0>X<POPRGB><PUSHRGB:0,0.502,0>Y<POPRGB>");
            assertThat(ChatTextParser.parse("<GHC><BHC>")).isEqualTo(WHITE + "<GHC><BHC>");
        }

        @Test
        void acceptsNativeSizeTag() {
            assertThat(ChatTextParser.parse("<SIZE:large>")).isEqualTo(WHITE + "<SIZE:large>");
        }
    }

    @Nested
    class ColorDisabledTests {

        @Test
        void removesColorDecorationsButKeepsOtherDecorations() {
            assertThat(ChatTextParser.parse(
                    "<color:red>A</color><size:large>B<rgb:1,0,0>C"
                            + "<pushrgb:1,0,0>D<poprgb><good>E<ghc>F", false))
                    .isEqualTo("A<SIZE:large>BCDEF");
        }

        @Test
        void removesNamedColorSpans() {
            assertThat(ChatTextParser.parse("<red>A</red><green>B</green>", false))
                    .isEqualTo("AB");
            assertThat(ChatTextParser.parse("<orange>C</orange><bad>D</bad><bhc>E", false))
                    .isEqualTo("CDE");
        }

        @Test
        void keepsNonColorDecorationsWhenColorsAreDisabled() {
            assertThat(ChatTextParser.parse("<line><space><size:small><image:tex>", false))
                    .isEqualTo("<LINE><SPACE><SIZE:small><IMAGE:tex>");
        }
    }

    @Nested
    class TextAndUnknownTagTests {

        @Test
        void keepsPlainTextAndUnknownOpeningTags() {
            assertThat(ChatTextParser.parse("plain")).isEqualTo(WHITE + "plain");
            assertThat(ChatTextParser.parse("<unknown>")).isEqualTo(WHITE + "<unknown>");
            assertThat(ChatTextParser.parse("<PLAYER> joined")).isEqualTo(WHITE + "<PLAYER> joined");
        }

        @Test
        void removesUnknownClosingAndEmptyTags() {
            assertThat(ChatTextParser.parse("</unknown>")).isEmpty();
            assertThat(ChatTextParser.parse("<> < >")).isEmpty();
        }

        @Test
        void handlesNullEmptyAndWhitespace() {
            assertThat(ChatTextParser.parse(null)).isEmpty();
            assertThat(ChatTextParser.parse("")).isEmpty();
            assertThat(ChatTextParser.parse("   ")).isEmpty();
        }

        @Test
        void keepsTextAroundTags() {
            assertThat(ChatTextParser.parse("one<line>two<b>three"))
                    .isEqualTo(WHITE + "one<LINE>two<b>three");
        }

        @Test
        void preservesUnknownTagsWithValuesAndTrimsKnownTagNames() {
            assertThat(ChatTextParser.parse("<foo:bar>")).isEqualTo(WHITE + "<foo:bar>");
            assertThat(ChatTextParser.parse("< line >")).isEqualTo(WHITE + "<LINE>");
        }
    }
}
