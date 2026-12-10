package io.github.brov3r.protegon.modules;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies the perk level boundaries used by the character guard.
 */
class CharacterGuardModuleTest {

    @Test
    void suspicionStringsCarryTheViolationAndPerkLevels() {
        assertThat(CharacterGuardModule.createSuspicion(
                CharacterTraitValidator.Violation.DUPLICATE_TRAIT))
                .isEqualTo("invalid character profile: DUPLICATE_TRAIT");
        assertThat(CharacterGuardModule.perkSyncSuspicion(1, 11, -1))
                .isEqualTo("invalid perk sync: sneak=1, strength=11, fitness=-1");
    }
}
