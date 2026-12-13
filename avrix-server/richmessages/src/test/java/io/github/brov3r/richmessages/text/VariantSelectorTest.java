package io.github.brov3r.richmessages.text;

import io.github.brov3r.richmessages.config.MessageTemplate;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

class VariantSelectorTest {
    private static final List<MessageTemplate> VARIANTS = List.of(
            new MessageTemplate("first", ""),
            new MessageTemplate("second", "")
    );

    @Test
    void randomSelectionDoesNotRepeatThePreviousVariant() {
        VariantSelector selector = new VariantSelector(new Random(7L));
        MessageTemplate previous = null;

        for (int index = 0; index < 50; index++) {
            MessageTemplate selected = selector.pick("test", VARIANTS);
            assertThat(selected).isNotNull();
            if (previous != null) {
                assertThat(selected.text()).isNotEqualTo(previous.text());
            }
            previous = selected;
        }
    }

    @Test
    void sequentialSelectionWrapsAround() {
        VariantSelector selector = new VariantSelector();

        assertThat(selector.next("test", VARIANTS).text()).isEqualTo("first");
        assertThat(selector.next("test", VARIANTS).text()).isEqualTo("second");
        assertThat(selector.next("test", VARIANTS).text()).isEqualTo("first");
    }

    @Test
    void doesNotRepeatTheSameTextWhenIndicesDiffer() {
        VariantSelector selector = new VariantSelector(new CyclingRandom(0, 1, 2));
        List<MessageTemplate> variants = List.of(
                new MessageTemplate("same", ""),
                new MessageTemplate("same", ""),
                new MessageTemplate("other", "")
        );

        MessageTemplate previous = null;
        for (int index = 0; index < 30; index++) {
            MessageTemplate selected = selector.pick("test", variants);
            if (previous != null) {
                assertThat(selected.text()).isNotEqualTo(previous.text());
            }
            previous = selected;
        }
    }

    @Test
    void resetsThePreviousChoiceWhenTheResolvedListChanges() {
        VariantSelector selector = new VariantSelector(new CyclingRandom(0, 0, 1));
        List<MessageTemplate> firstList = List.of(
                new MessageTemplate("first", ""),
                new MessageTemplate("second", "")
        );
        List<MessageTemplate> secondList = List.of(
                new MessageTemplate("first", ""),
                new MessageTemplate("second", "")
        );

        assertThat(selector.pick("test", firstList).text()).isEqualTo("first");
        assertThat(selector.pick("test", secondList).text()).isEqualTo("first");
    }

    @Test
    void remembersThePreviousTextPerResolvedListIdentity() {
        VariantSelector selector = new VariantSelector(new CyclingRandom(0, 0, 0));
        List<MessageTemplate> firstList = List.of(
                new MessageTemplate("first-1", ""),
                new MessageTemplate("first-2", "")
        );
        List<MessageTemplate> secondList = List.of(
                new MessageTemplate("second-1", ""),
                new MessageTemplate("second-2", "")
        );

        assertThat(selector.pick("test", firstList).text()).isEqualTo("first-1");
        assertThat(selector.pick("test", secondList).text()).isEqualTo("second-1");
        assertThat(selector.pick("test", firstList).text()).isEqualTo("first-2");
    }

    @Test
    void emptyListsReturnNull() {
        VariantSelector selector = new VariantSelector();

        assertThat(selector.pick("test", List.of())).isNull();
        assertThat(selector.next("test", List.of())).isNull();
        assertThat(selector.pick("test", null)).isNull();
        assertThat(selector.next("test", null)).isNull();
    }

    @Test
    void singleVariantIsAlwaysReturned() {
        VariantSelector selector = new VariantSelector();
        List<MessageTemplate> single = List.of(new MessageTemplate("only", ""));

        assertThat(selector.pick("test", single).text()).isEqualTo("only");
        assertThat(selector.pick("test", single).text()).isEqualTo("only");
        assertThat(selector.next("test", single).text()).isEqualTo("only");
    }

    private static final class CyclingRandom extends Random {
        private final int[] values;
        private int position;

        private CyclingRandom(int... values) {
            this.values = values;
        }

        @Override
        public int nextInt(int bound) {
            int value = values[position % values.length];
            position++;
            return Math.floorMod(value, bound);
        }
    }
}
