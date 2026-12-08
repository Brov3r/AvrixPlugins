package io.github.brov3r.chatx.ui.message;

import com.lixui.graphics.Color;
import io.github.brov3r.chatx.settings.ChatFontSize;
import io.github.brov3r.chatx.ui.message.ChatMarkupParser.Run;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChatMarkupParserTest {
    private static final Color DEFAULT = Color.hex("#102030");
    private static final Color RED = Color.rgb(255, 0, 0);
    private static final Color GREEN = Color.rgb(0, 255, 0);
    private static final Color BLUE = Color.rgb(0, 0, 1f);

    @Test
    void emptyInputProducesNoRuns() {
        assertThat(ChatMarkupParser.parse(null, DEFAULT)).isEmpty();
        assertThat(ChatMarkupParser.parse("", DEFAULT)).isEmpty();
    }

    @Test
    void plainTextUsesTheDefaultColor() {
        assertThat(ChatMarkupParser.parse("hello", DEFAULT))
                .containsExactly(new Run("hello", DEFAULT));
    }

    @Test
    void lineAndSpaceTagsProduceTextPieces() {
        assertThat(ChatMarkupParser.parse("a<LINE>b<SPACE>c", DEFAULT))
                .containsExactly(new Run("a\nb c", DEFAULT));
    }

    @Test
    void brTagStartsANewParagraph() {
        assertThat(ChatMarkupParser.parse("a<BR>b", DEFAULT))
                .containsExactly(new Run("a\n\nb", DEFAULT));
    }

    @Test
    void rgbTagAcceptsFloatChannels() {
        assertThat(ChatMarkupParser.parse("a<RGB:1,0.5,0>b", DEFAULT))
                .containsExactly(
                        new Run("a", DEFAULT),
                        new Run("b", Color.rgb(1f, 0.5f, 0f)));
    }

    @Test
    void rgbTagAcceptsByteChannels() {
        assertThat(ChatMarkupParser.parse("a<RGB:255,0,0>b", DEFAULT))
                .containsExactly(new Run("a", DEFAULT), new Run("b", RED));
    }

    @Test
    void rgbChannelsAreClampedToTheirRange() {
        assertThat(ChatMarkupParser.parse("a<RGB:300,-5,0>b", DEFAULT))
                .containsExactly(new Run("a", DEFAULT), new Run("b", RED));
        assertThat(ChatMarkupParser.parse("a<RGB:1.5,-0.5,0>b", DEFAULT))
                .containsExactly(new Run("a", DEFAULT), new Run("b", Color.rgb(1f, 0f, 0f)));
    }

    @Test
    void pushAndPopRestoreNestedColors() {
        List<Run> runs = ChatMarkupParser.parse(
                "<PUSHRGB:1,0,0>red<PUSHRGB:0,1,0>green<POPRGB>still red<POPRGB>base",
                DEFAULT);

        assertThat(runs).containsExactly(
                new Run("red", RED),
                new Run("green", GREEN),
                new Run("still red", RED),
                new Run("base", DEFAULT));
    }

    @Test
    void popWithoutPushLeavesTheCurrentColorAlone() {
        assertThat(ChatMarkupParser.parse("<RED>a<POPRGB>b", DEFAULT))
                .containsExactly(new Run("ab", RED));
    }

    @Test
    void repeatedIdenticalColorsDoNotSplitRuns() {
        assertThat(ChatMarkupParser.parse("a<RGB:1,0,0><RGB:1,0,0>b", DEFAULT))
                .containsExactly(new Run("a", DEFAULT), new Run("b", RED));
    }

    @Test
    void tagsAreCaseInsensitive() {
        assertThat(ChatMarkupParser.parse("a<line>b<space>c<rgb:0,0,1>d", DEFAULT))
                .containsExactly(
                        new Run("a\nb c", DEFAULT),
                        new Run("d", BLUE));
    }

    @Test
    void unknownTagsArePreservedAsText() {
        assertThat(ChatMarkupParser.parse("a<FOO:b>c", DEFAULT))
                .containsExactly(new Run("a<FOO:b>c", DEFAULT));
    }

    @Test
    void malformedColorTagsArePreservedAsText() {
        assertThat(ChatMarkupParser.parse("a<RGB:1,2>b", DEFAULT))
                .containsExactly(new Run("a<RGB:1,2>b", DEFAULT));
        assertThat(ChatMarkupParser.parse("a<RGB:red,green,blue>b", DEFAULT))
                .containsExactly(new Run("a<RGB:red,green,blue>b", DEFAULT));
    }

    @Test
    void structuralTagsAreRemoved() {
        String markup = "abc<CENTRE>d<LEFT>e<RIGHT>fghij<INDENT:2>k<SETX:3>l<IMAGE:tex,1,2>m"
                + "<IMAGECENTRE:tex,1,2>n<VIDEOCENTRE:tex,1,2>o<JOYPAD:pad>pq";

        assertThat(ChatMarkupParser.parse(markup, DEFAULT))
                .containsExactly(new Run("abcdefghijklmnopq", DEFAULT));
    }

    @Test
    void explicitSizeAndColorResetWithTextStyle() {
        assertThat(ChatMarkupParser.parse("<SIZE:large><RED>big<TEXT>plain", DEFAULT))
                .containsExactly(new Run("big", RED, ChatFontSize.LARGE), new Run("plain", DEFAULT));
    }

    @Test
    void unsupportedArgumentsLeaveTheTagVisible() {
        assertThat(ChatMarkupParser.parse("a<BR:x>b", DEFAULT))
                .containsExactly(new Run("a<BR:x>b", DEFAULT));
        assertThat(ChatMarkupParser.parse("a<POPRGB:x>b", DEFAULT))
                .containsExactly(new Run("a<POPRGB:x>b", DEFAULT));
    }

    @Test
    void textMadeOnlyOfRemovedTagsProducesNoRuns() {
        assertThat(ChatMarkupParser.parse("<SIZE:large><TEXT>", DEFAULT)).isEmpty();
    }

    @Test
    void escapedAngleBracketsAreDecoded() {
        assertThat(ChatMarkupParser.parse("&lt;RGB:1,0,0&gt;", DEFAULT))
                .containsExactly(new Run("<RGB:1,0,0>", DEFAULT));
        assertThat(ChatMarkupParser.parse("&amp;lt;", DEFAULT))
                .containsExactly(new Run("&lt;", DEFAULT));
    }

    @Test
    void defaultColorIsRequired() {
        assertThatThrownBy(() -> ChatMarkupParser.parse("text", null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void bracketImageTagsAreRenderedAsMusicNotes() {
        assertThat(ChatMarkupParser.parse("[img=music] hello [img=music]", DEFAULT))
                .containsExactly(
                        new Run("\u266A", DEFAULT, null, true),
                        new Run(" hello ", DEFAULT),
                        new Run("\u266A", DEFAULT, null, true));
    }

    @Test
    void nativeMusicImageTagsAreRenderedAsMusicNotes() {
        assertThat(ChatMarkupParser.parse("<IMAGE:Icon_music_notes,18,12>song", DEFAULT))
                .containsExactly(new Run("\u266A", DEFAULT, null, true), new Run("song", DEFAULT));
    }

    @Test
    void bracketColorTagsChangeAndResetTheColor() {
        assertThat(ChatMarkupParser.parse("[col=255,0,0]red[/]base", DEFAULT))
                .containsExactly(new Run("red", RED), new Run("base", DEFAULT));
    }

    @Test
    void unknownBracketTagsArePreservedAsText() {
        assertThat(ChatMarkupParser.parse("a[unknown]b", DEFAULT))
                .containsExactly(new Run("a[unknown]b", DEFAULT));
    }
}
