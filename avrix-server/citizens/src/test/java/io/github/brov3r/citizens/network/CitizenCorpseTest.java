package io.github.brov3r.citizens.network;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CitizenCorpseTest {
    @Test
    void capLeavesOneUsablePointOnShortScalesAndNeverRepairsOrReplacesBrokenWeapons() {
        assertEquals(5, CitizenCorpse.cappedCondition(100, 100, 5));
        assertEquals(1, CitizenCorpse.cappedCondition(10, 10, 5));
        assertEquals(0, CitizenCorpse.cappedCondition(0, 10, 5));
        assertEquals(2, CitizenCorpse.cappedCondition(2, 100, 5));
        assertEquals(9, CitizenCorpse.cappedCondition(9, 10, 0));
    }
}
