package io.github.brov3r.citizens.npc;

import org.spongepowered.configurate.ConfigurationNode;

import java.util.List;

/**
 * Equipment assigned to newly spawned survivors and limits for their combat supplies.
 */
record CombatGear(boolean equip, int firearmPercent, int spareMagazines, int deathConditionPercent) {
    static final String PISTOL = "Base.Pistol";
    static final String HAMMER = "Base.Hammer";
    static final String BAT = "Base.BaseballBat";

    static CombatGear load(ConfigurationNode root) {
        ConfigurationNode gear = root == null ? null : root.node("combatGear");
        boolean enabled = root != null && Routines.readBoolean(root.node("combat", "enabled"), false)
                && Routines.readBoolean(gear.node("equipWanderers"), true);
        boolean ranged = enabled && Routines.readBoolean(root.node("combat", "ranged"), true);
        return new CombatGear(enabled,
                ranged ? Routines.readClampedInt(gear.node("firearmPercent"), 30, 0, 100) : 0,
                Routines.readClampedInt(gear == null ? null : gear.node("spareMagazines"), 2, 0, 10),
                Routines.readClampedInt(gear == null ? null : gear.node("deathConditionPercent"), 5, 0, 100));
    }

    String weapon(int roll) {
        if (!equip) {
            return "";
        }
        return roll < firearmPercent ? PISTOL : (roll & 1) == 0 ? BAT : HAMMER;
    }

    static List<String> backup(String hand) {
        return PISTOL.equals(hand) ? List.of(HAMMER) : List.of();
    }
}
