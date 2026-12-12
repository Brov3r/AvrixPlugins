package com.avrix.api.utils;

import com.avrix.api.permissions.PermissionsManager;
import zombie.SandboxOptions;
import zombie.SandboxOptions.SandboxOption;
import zombie.characters.Capability;
import zombie.characters.CharacterStat;
import zombie.characters.IsoGameCharacter.XP;
import zombie.characters.IsoGameCharacter.XPMultiplier;
import zombie.characters.IsoPlayer;
import zombie.characters.NetworkPlayerAI;
import zombie.characters.skills.PerkFactory;
import zombie.config.DoubleConfigOption;
import zombie.network.GameServer;

/**
 * Helpers for reading and changing player perk experience and levels.
 * <p>
 * Change experience on the game thread, in single-player or on the multiplayer
 * server. The game saves changes through its normal player save cycle.
 * Actor-aware overloads require the {@link Capability#AddXP} capability.
 */
public final class ExperienceUtils {

    private static final int MAX_LEVEL = 10;
    // Bounds the combined vanilla trait, skill and nutrition boosts before the other multipliers.
    private static final double BUILT_IN_BOOST_BOUND = 5.0;

    private ExperienceUtils() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Resolves a perk by its identifier or display name.
     *
     * @param name perk identifier or name
     * @return matching perk, or {@code null} when the name is unknown
     */
    public static PerkFactory.Perk getPerk(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }

        String cleanName = name.strip();
        PerkFactory.Perk perk = PerkFactory.getPerkFromName(cleanName);
        if (perk == null) {
            perk = PerkFactory.Perks.FromString(cleanName);
        }
        return isPerk(perk) ? perk : null;
    }

    /**
     * Returns the current experience for a perk.
     *
     * @param player target player
     * @param perk   target perk
     * @return current experience, or {@code 0} when the player or perk is invalid
     */
    public static float getXp(IsoPlayer player, PerkFactory.Perk perk) {
        return player == null || !isPerk(perk) ? 0.0f : player.getXp().getXP(perk);
    }

    /**
     * Returns the current level for a perk.
     *
     * @param player target player
     * @param perk   target perk
     * @return perk level, or {@code 0} when the player or perk is invalid
     */
    public static int getLevel(IsoPlayer player, PerkFactory.Perk perk) {
        return player == null || !isPerk(perk) ? 0 : player.getPerkLevel(perk);
    }

    /**
     * Adds experience using the game's multipliers, sleep and nutrition rules, and XP cap.
     *
     * @param player target player
     * @param perk   target perk
     * @param amount experience amount; may be negative to remove experience
     * @return {@code true} if the player's perk experience changed
     */
    public static boolean addXp(IsoPlayer player, PerkFactory.Perk perk, float amount) {
        if (!Float.isFinite(amount) || amount == 0.0f || !canChange(player, perk) || player.isAsleep()) {
            return false;
        }

        XP experience = player.getXp();
        float previous = experience.getXP(perk);
        if (!isValidXp(perk, previous) || (amount > 0.0f && previous == perk.getTotalXpForLevel(MAX_LEVEL))
                || (amount < 0.0f && previous == 0.0f) || !canApplyMultipliers(experience, perk, amount)) {
            return false;
        }
        experience.AddXP(perk, amount, false, true, true, GameServer.server);
        float current = experience.getXP(perk);
        if (current == previous || !isValidXp(perk, current)) {
            return false;
        }
        syncXp(player);
        return true;
    }

    /**
     * Adds experience to a perk after checking the actor's capability.
     *
     * @param actor  player performing the action
     * @param player target player
     * @param perk   target perk
     * @param amount experience amount
     * @return {@code true} if the actor is allowed and the change was applied
     */
    public static boolean addXp(IsoPlayer actor, IsoPlayer player, PerkFactory.Perk perk, float amount) {
        return PermissionsManager.hasCapability(actor, Capability.AddXP) && addXp(player, perk, amount);
    }

    /**
     * Removes experience using the same game rules and multipliers as adding it.
     *
     * @param player target player
     * @param perk   target perk
     * @param amount positive experience amount to remove
     * @return {@code true} if the change was applied
     */
    public static boolean removeXp(IsoPlayer player, PerkFactory.Perk perk, float amount) {
        return amount > 0.0f && addXp(player, perk, -amount);
    }

    /**
     * Removes experience from a perk after checking the actor's capability.
     *
     * @param actor  player performing the action
     * @param player target player
     * @param perk   target perk
     * @param amount positive experience amount to remove
     * @return {@code true} if the actor is allowed and the change was applied
     */
    public static boolean removeXp(IsoPlayer actor, IsoPlayer player, PerkFactory.Perk perk, float amount) {
        return PermissionsManager.hasCapability(actor, Capability.AddXP) && removeXp(player, perk, amount);
    }

    /**
     * Sets the exact experience and corresponding level, without gameplay XP modifiers.
     * A living target may be asleep. The requested value must be within the perk's cap.
     *
     * @param player target player
     * @param perk   target perk
     * @param xp     target experience
     * @return {@code true} if experience or level changed
     */
    public static boolean setXp(IsoPlayer player, PerkFactory.Perk perk, float xp) {
        return canChange(player, perk) && isValidXp(perk, xp)
                && setProgress(player, perk, xp, levelForXp(perk, xp));
    }

    /**
     * Sets the absolute experience for a perk after checking the actor's capability.
     *
     * @param actor  player performing the action
     * @param player target player
     * @param perk   target perk
     * @param xp     target experience
     * @return {@code true} if the actor is allowed and the value was applied
     */
    public static boolean setXp(IsoPlayer actor, IsoPlayer player, PerkFactory.Perk perk, float xp) {
        return PermissionsManager.hasCapability(actor, Capability.AddXP) && setXp(player, perk, xp);
    }

    /**
     * Sets a perk level and the experience required to reach it, without gameplay XP modifiers.
     * A living target may be asleep. Progress within an already matching level is preserved.
     *
     * @param player target player
     * @param perk   target perk
     * @param level  target level from 0 to 10
     * @return {@code true} if level or experience changed
     */
    public static boolean setLevel(IsoPlayer player, PerkFactory.Perk perk, int level) {
        if (level < 0 || level > MAX_LEVEL || !canChange(player, perk)) {
            return false;
        }
        float current = getXp(player, perk);
        if (player.getPerkLevel(perk) == level && isValidXp(perk, current) && levelForXp(perk, current) == level) {
            return false;
        }
        return setProgress(player, perk, perk.getTotalXpForLevel(level), level);
    }

    /**
     * Sets the level of a perk after checking the actor's capability.
     *
     * @param actor  player performing the action
     * @param player target player
     * @param perk   target perk
     * @param level  target level
     * @return {@code true} if the actor is allowed and the value was applied
     */
    public static boolean setLevel(IsoPlayer actor, IsoPlayer player, PerkFactory.Perk perk, int level) {
        return PermissionsManager.hasCapability(actor, Capability.AddXP) && setLevel(player, perk, level);
    }

    private static boolean isPerk(PerkFactory.Perk perk) {
        return perk != null && perk != PerkFactory.Perks.None && perk != PerkFactory.Perks.MAX;
    }

    private static boolean canChange(IsoPlayer player, PerkFactory.Perk perk) {
        return isPerk(perk) && PerkFactory.PerkList.contains(perk) && GameplayPlayer.canChange(player)
                && perk.getTotalXpForLevel(MAX_LEVEL) > 0.0f && player.getNetworkCharacterAI() != null;
    }

    private static boolean isValidXp(PerkFactory.Perk perk, float xp) {
        return Float.isFinite(xp) && xp >= 0.0f && xp <= perk.getTotalXpForLevel(MAX_LEVEL);
    }

    private static int levelForXp(PerkFactory.Perk perk, float xp) {
        int level = MAX_LEVEL;
        while (level > 0 && perk.getTotalXpForLevel(level) > xp) {
            level--;
        }
        return level;
    }

    private static boolean canApplyMultipliers(XP experience, PerkFactory.Perk perk, float amount) {
        SandboxOptions options = SandboxOptions.instance;
        DoubleConfigOption sandboxMultiplier = options.multipliersConfig.xpMultiplierGlobal;
        if (!options.multipliersConfig.xpMultiplierGlobalToggle.getValue()) {
            SandboxOption option = options.getOptionByName("MultiplierConfig." + perk.getId());
            if (option == null || !(option.asConfigOption() instanceof DoubleConfigOption perPerk)) {
                return false;
            }
            sandboxMultiplier = perPerk;
        }
        double serverMultiplier = sandboxMultiplier.getValue();
        double temporaryBoost = Math.max(1.0, experience.getMultiplier(perk));
        // Avoid overflow in the game's float arithmetic, including overflow before a zero sandbox multiplier.
        return Double.isFinite(serverMultiplier) && serverMultiplier >= 0.0
                && Math.abs((double) amount) * BUILT_IN_BOOST_BOUND * temporaryBoost
                * Math.max(1.0, serverMultiplier) <= Float.MAX_VALUE;
    }

    private static boolean setProgress(IsoPlayer player, PerkFactory.Perk perk, float xp, int level) {
        XP experience = player.getXp();
        float previous = experience.getXP(perk);
        int previousLevel = player.getPerkLevel(perk);
        if (previous == xp && previousLevel == level) {
            return false;
        }
        experience.xpMap.put(perk, xp);
        if (previousLevel != level) {
            player.setPerkLevelDebug(perk, level);
        }
        XPMultiplier boost = experience.getMultiplierMap().get(perk);
        if (boost != null && boost.minLevel >= 1 && boost.maxLevel <= MAX_LEVEL && boost.minLevel <= boost.maxLevel) {
            float minimum = perk.getTotalXpForLevel(boost.minLevel - 1);
            float maximum = perk.getTotalXpForLevel(boost.maxLevel);
            if ((previous >= minimum && xp < minimum) || (previous < maximum && xp >= maximum)) {
                experience.getMultiplierMap().remove(perk);
            }
        }
        if (perk == PerkFactory.Perks.Fitness) {
            player.getStats().set(CharacterStat.FITNESS, (level / 5.0f) - 1.0f);
        }
        syncXp(player);
        return true;
    }

    private static void syncXp(IsoPlayer player) {
        NetworkPlayerAI ai = player.getNetworkCharacterAI();
        ai.updateXpChecker();
        if (GameServer.server) {
            // This is also the route used by the periodic player update.
            ai.syncXp();
        }
    }
}
