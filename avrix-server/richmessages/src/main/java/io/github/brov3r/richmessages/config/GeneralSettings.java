package io.github.brov3r.richmessages.config;

import org.spongepowered.configurate.objectmapping.ConfigSerializable;

/**
 * Shared text and color settings used while rendering messages.
 *
 * @param colorsEnabled       whether message colors are applied
 * @param defaultColor        color used when a message has no explicit color
 * @param bareHands           weapon label for an unarmed attacker
 * @param unknownAttacker     attacker label when the cause cannot be resolved
 * @param zombieAttacker      attacker label for a zombie kill
 * @param environmentAttacker attacker label for an environmental death
 * @param distanceFormat      format string for the {@code <DISTANCE>} placeholder
 */
@ConfigSerializable
public record GeneralSettings(
        boolean colorsEnabled,
        String defaultColor,
        String bareHands,
        String unknownAttacker,
        String zombieAttacker,
        String environmentAttacker,
        String distanceFormat
) {

    /**
     * Creates general settings with safe defaults for omitted values.
     *
     * @param colorsEnabled       whether message colors are applied
     * @param defaultColor        color used when a message has no explicit color;
     *                            {@code null} becomes an empty string
     * @param bareHands           weapon label for an unarmed attacker; blank or
     *                            absent values fall back to {@code Bare hands}
     * @param unknownAttacker     attacker label when the cause cannot be resolved;
     *                            blank or absent values fall back to {@code Unknown}
     * @param zombieAttacker      attacker label for a zombie kill; blank or absent
     *                            values fall back to {@code Zombie}
     * @param environmentAttacker attacker label for an environmental death; blank or
     *                            absent values fall back to {@code Environment}
     * @param distanceFormat      format string for the {@code <DISTANCE>}
     *                            placeholder; blank or absent values fall back to
     *                            {@code %.1f}
     */
    public GeneralSettings {
        if (defaultColor == null) {
            defaultColor = "";
        }
        if (bareHands == null || bareHands.isBlank()) {
            bareHands = "Bare hands";
        }
        if (unknownAttacker == null || unknownAttacker.isBlank()) {
            unknownAttacker = "Unknown";
        }
        if (zombieAttacker == null || zombieAttacker.isBlank()) {
            zombieAttacker = "Zombie";
        }
        if (environmentAttacker == null || environmentAttacker.isBlank()) {
            environmentAttacker = "Environment";
        }
        if (distanceFormat == null || distanceFormat.isBlank()) {
            distanceFormat = "%.1f";
        }
    }

    /**
     * Returns the default settings used when the configuration section is absent.
     *
     * @return default general settings
     */
    public static GeneralSettings defaults() {
        return new GeneralSettings(true, "", "Bare hands", "Unknown", "Zombie", "Environment", "%.1f");
    }
}
