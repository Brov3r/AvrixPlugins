package io.github.brov3r.chatx.ui.message;

import io.github.brov3r.chatx.ui.message.ChatLinks.Link;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChatLinksTest {

    @Test
    void reportsExactUtf16Coordinates() {
        String text = "\uD83D\uDE00 https://example.com/a_(b) и discord.gg/code.";

        List<Link> links = ChatLinks.find(text);

        assertThat(links).hasSize(2);
        Link first = links.get(0);
        assertThat(first.start()).isEqualTo(3);
        assertThat(first.end()).isEqualTo(28);
        assertThat(text.substring(first.start(), first.end())).isEqualTo("https://example.com/a_(b)");
        assertThat(first.target().toString()).isEqualTo("https://example.com/a_(b)");
        Link second = links.get(1);
        assertThat(text.substring(second.start(), second.end())).isEqualTo("discord.gg/code");
        assertThat(second.target().toString()).isEqualTo("https://discord.gg/code");
    }

    @Test
    void findsLinksOnDifferentLinesInSourceOrder() {
        String text = "первый example.com\nвторой https://discord.gg/code\nтретий t.me/chatx";

        List<Link> links = ChatLinks.find(text);

        assertThat(links).extracting(link -> text.substring(link.start(), link.end()))
                .containsExactly("example.com", "https://discord.gg/code", "t.me/chatx");
    }

    @Test
    void convertsBareDomainsToHttpsTargets() {
        List<Link> links = ChatLinks.find("YOUTU.BE/abc, www.foo.com и discord.gg/code");

        assertThat(links).extracting(link -> link.target().toString())
                .containsExactly("https://youtu.be/abc", "https://www.foo.com", "https://discord.gg/code");
    }

    @Test
    void requiresAPopularZoneForBareDomains() {
        assertThat(ChatLinks.find("alice.smith")).isEmpty();
        assertThat(ChatLinks.find("www.foo.unusual")).isEmpty();
        assertThat(ChatLinks.find("foo.bar")).isEmpty();
        assertThat(ChatLinks.find("версия 1.2.3")).isEmpty();
    }

    @Test
    void acceptsAnyValidZoneWithAnExplicitScheme() {
        List<Link> links = ChatLinks.find("https://alice.smith и http://foo.unusual/path");

        assertThat(links).extracting(link -> link.target().getHost())
                .containsExactly("alice.smith", "foo.unusual");
    }

    @Test
    void matchesSchemeAndHostIgnoringCase() {
        Link link = ChatLinks.find("HTTPS://EXAMPLE.COM/Path").getFirst();

        assertThat(link.target().getScheme()).isEqualTo("https");
        assertThat(link.target().getHost()).isEqualTo("example.com");
        assertThat(link.target().getRawPath()).isEqualTo("/Path");
    }

    @Test
    void convertsInternationalHostsToPunycode() {
        List<Link> links = ChatLinks.find("сайт пример.рф и https://münchen.de/straße");

        assertThat(links).hasSize(2);
        assertThat(links.get(0).target().toString()).isEqualTo("https://xn--e1afmkfd.xn--p1ai");
        assertThat(links.get(1).target().getHost()).isEqualTo("xn--mnchen-3ya.de");
        assertThat(links.get(1).target().toASCIIString())
                .isEqualTo("https://xn--mnchen-3ya.de/stra%C3%9Fe");
    }

    @Test
    void keepsUnicodePaths() {
        Link link = ChatLinks.find("https://ru.wikipedia.org/wiki/Москва").getFirst();

        assertThat(link.target().getPath()).isEqualTo("/wiki/Москва");
        assertThat(link.target().toASCIIString())
                .isEqualTo("https://ru.wikipedia.org/wiki/%D0%9C%D0%BE%D1%81%D0%BA%D0%B2%D0%B0");
    }

    @Test
    void keepsQueriesFragmentsAndEscapes() {
        Link link = ChatLinks.find("https://example.com/a%20b?q=a%2Fb#top").getFirst();

        assertThat(link.target().getRawPath()).isEqualTo("/a%20b");
        assertThat(link.target().getRawQuery()).isEqualTo("q=a%2Fb");
        assertThat(link.target().getFragment()).isEqualTo("top");
    }

    @Test
    void rejectsMalformedEscapes() {
        assertThat(ChatLinks.find("https://example.com/100%")).isEmpty();
        assertThat(ChatLinks.find("https://example.com/%zz")).isEmpty();
    }

    @Test
    void acceptsExplicitLocalAddressesOnly() {
        Link link = ChatLinks.find("http://127.0.0.1:8080/path?x=1").getFirst();

        assertThat(link.target().getScheme()).isEqualTo("http");
        assertThat(link.target().getHost()).isEqualTo("127.0.0.1");
        assertThat(link.target().getPort()).isEqualTo(8080);
        assertThat(link.target().getRawPath()).isEqualTo("/path");
        assertThat(ChatLinks.find("127.0.0.1 и 192.168.1.1:8080")).isEmpty();
    }

    @Test
    void acceptsPortsInTheValidRange() {
        List<Link> links = ChatLinks.find("example.com:1 и example.com:65535");

        assertThat(links).extracting(link -> link.target().getPort()).containsExactly(1, 65535);
    }

    @Test
    void rejectsPortsOutsideTheValidRange() {
        assertThat(ChatLinks.find("example.com:0")).isEmpty();
        assertThat(ChatLinks.find("example.com:65536")).isEmpty();
        assertThat(ChatLinks.find("example.com:70000")).isEmpty();
        assertThat(ChatLinks.find("example.com:8a")).isEmpty();
    }

    @Test
    void rejectsUserInfoEmailsAndBareDottedNames() {
        assertThat(ChatLinks.find("https://user@example.com")).isEmpty();
        assertThat(ChatLinks.find("пишите на bob@example.com")).isEmpty();
        assertThat(ChatLinks.find("@alice.smith")).isEmpty();
        assertThat(ChatLinks.find("alice.smith@example.com")).isEmpty();
    }

    @Test
    void rejectsForeignSchemesWithoutExtractingTheirHosts() {
        assertThat(ChatLinks.find("ftp://example.com")).isEmpty();
        assertThat(ChatLinks.find("javascript:example.com")).isEmpty();
        assertThat(ChatLinks.find("file:///a.com")).isEmpty();
        assertThat(ChatLinks.find("mailto:bob@example.com")).isEmpty();
    }

    @Test
    void rejectsBackslashesAndControlCharacters() {
        assertThat(ChatLinks.find("example.com\\path")).isEmpty();
        assertThat(ChatLinks.find("https://example.com" + (char) 0)).isEmpty();
    }

    @Test
    void trimsSurroundingPunctuationAndQuotes() {
        String text = "\"https://example.com\", «discord.gg/code»... (example.com) Встреча в 10:30.";

        List<Link> links = ChatLinks.find(text);

        assertThat(links).extracting(link -> text.substring(link.start(), link.end()))
                .containsExactly("https://example.com", "discord.gg/code", "example.com");
    }

    @Test
    void keepsBalancedParenthesesInsidePaths() {
        Link link = ChatLinks.find("Смотри (https://example.com/a_(b)).").getFirst();

        assertThat(link.target().toString()).isEqualTo("https://example.com/a_(b)");
    }

    @Test
    void trimsSeveralBracketsMixedWithPunctuation() {
        String text = "Смотри https://example.com/a_(b))),) и ещё example.com...";

        List<Link> links = ChatLinks.find(text);

        assertThat(links).extracting(link -> text.substring(link.start(), link.end()))
                .containsExactly("https://example.com/a_(b)", "example.com");
        assertThat(links.getFirst().target().toString()).isEqualTo("https://example.com/a_(b)");
    }

    @Test
    void keepsTheWholePathOfTheSameHostInOneLink() {
        List<Link> links = ChatLinks.find("https://example.com/example.com");

        assertThat(links).hasSize(1);
        assertThat(links.getFirst().target().toString()).isEqualTo("https://example.com/example.com");
    }

    @Test
    void returnsAnImmutableListAndIgnoresPlainSentences() {
        List<Link> links = ChatLinks.find("Смотри example.com");

        assertThatThrownBy(() -> links.add(new Link(0, 1, URI.create("https://example.com"))))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThat(ChatLinks.find("Привет. Как дела? Созвонимся в 10:30.")).isEmpty();
        assertThat(ChatLinks.find("")).isEmpty();
        assertThat(ChatLinks.find(null)).isEmpty();
    }
}
