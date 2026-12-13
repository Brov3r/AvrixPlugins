package io.github.brov3r.survivex.player;

import com.avrix.api.commands.CommandContext;
import io.github.brov3r.survivex.command.CommandBook;
import zombie.characters.BodyDamage.BodyDamage;
import zombie.characters.BodyDamage.BodyPart;
import zombie.characters.CharacterStat;
import zombie.characters.IsoPlayer;
import zombie.core.properties.IsoObjectChange;
import zombie.network.GameServer;
import zombie.network.PacketTypes;
import zombie.network.packets.BodyPartSyncPacket;
import zombie.network.packets.INetworkPacket;
import zombie.network.packets.SyncPlayerFieldsPacket;
import zombie.network.packets.SyncPlayerStatsPacket;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Registers the health, infection, fire and life commands that act on a single player.
 * <p>
 * Every command requires its own {@code survivex.<name>} permission.
 * Feed, heal, infection, cure and extinguish fall back to the sender only when no username is
 * supplied; burn and kill require an explicit username. Infection and cure additionally require
 * the matching {@code survivex.<name>.others} permission when another player is targeted.
 * An unknown username is reported as not found and never resolves to the sender. Suicide always
 * targets the sender, accepts no arguments and only succeeds while the sender is alive.
 */
public final class HealthCommands {

    private static final String FEED = "feed";
    private static final String HEAL = "heal";
    private static final String INFECTION = "infection";
    private static final String CURE = "cure";
    private static final String EXTINGUISH = "extinguish";
    private static final String BURN = "burn";
    private static final String KILL = "kill";
    private static final String SUICIDE = "suicide";

    private static final String FEED_USAGE = "/feed [player]";
    private static final String HEAL_USAGE = "/heal [player]";
    private static final String INFECTION_USAGE = "/infection [player]";
    private static final String CURE_USAGE = "/cure [player]";
    private static final String EXTINGUISH_USAGE = "/extinguish [player]";
    private static final String BURN_USAGE = "/burn <player>";
    private static final String KILL_USAGE = "/kill <player>";
    private static final String SUICIDE_USAGE = "/suicide";

    private static final String PERMISSION_FEED = "survivex.feed";
    private static final String PERMISSION_HEAL = "survivex.heal";
    private static final String PERMISSION_INFECTION = "survivex.infection";
    private static final String PERMISSION_INFECTION_OTHERS = "survivex.infection.others";
    private static final String PERMISSION_CURE = "survivex.cure";
    private static final String PERMISSION_CURE_OTHERS = "survivex.cure.others";
    private static final String PERMISSION_EXTINGUISH = "survivex.extinguish";
    private static final String PERMISSION_BURN = "survivex.burn";
    private static final String PERMISSION_KILL = "survivex.kill";
    private static final String PERMISSION_SUICIDE = "survivex.suicide";

    private static final int NO_COOLDOWN = 0;
    private static final boolean OPTIONAL_TARGET = false;
    private static final boolean REQUIRED_TARGET = true;
    private static final String UNKNOWN_PLAYER = "UnknownPlayer";

    /**
     * Prevents instantiation of the command registrar.
     *
     * @throws UnsupportedOperationException always
     */
    private HealthCommands() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Registers the health, infection, fire and life commands on the given command book.
     * <p>
     * Suicide requires its own permission, accepts no arguments and always targets the sender.
     * All commands require a matching permission; feed, heal, infection, cure and extinguish accept
     * an optional online player name, while burn and kill require one. Infection and cure need the
     * matching {@code survivex.<name>.others} permission when another player is targeted.
     *
     * @param book command book that receives the command definitions
     */
    public static void register(CommandBook book) {
        book.messages(messages());

        book.add(FEED, "satiate", FEED_USAGE, PERMISSION_FEED, NO_COOLDOWN,
                context -> feed(book, context));
        book.add(HEAL, null, HEAL_USAGE, PERMISSION_HEAL, NO_COOLDOWN,
                context -> heal(book, context));
        book.add(INFECTION, null, INFECTION_USAGE, PERMISSION_INFECTION, NO_COOLDOWN,
                context -> infection(book, context));
        book.add(CURE, null, CURE_USAGE, PERMISSION_CURE, NO_COOLDOWN,
                context -> cure(book, context));
        book.add(EXTINGUISH, "douse", EXTINGUISH_USAGE, PERMISSION_EXTINGUISH, NO_COOLDOWN,
                context -> extinguish(book, context));
        book.add(BURN, "ignite", BURN_USAGE, PERMISSION_BURN, NO_COOLDOWN,
                context -> burn(book, context));
        book.add(KILL, "slay", KILL_USAGE, PERMISSION_KILL, NO_COOLDOWN,
                context -> kill(book, context));
        book.add(SUICIDE, "respawnme", SUICIDE_USAGE, PERMISSION_SUICIDE, NO_COOLDOWN,
                context -> suicide(book, context));
    }

    private static Map<String, String> messages() {
        return Map.ofEntries(
                Map.entry("health-cure-self", "Your Knox infection has been cured."),
                Map.entry("health-cure-target", "Cured the Knox infection of {0}."),
                Map.entry("health-cure-none-self", "You do not have the Knox infection."),
                Map.entry("health-cure-none-target", "{0} does not have the Knox infection."),
                Map.entry("health-infection-self", "Knox infection: {0}. Infection level: {1}%."),
                Map.entry("health-infection-target", "{0} - Knox infection: {1}. Infection level: {2}%."),
                Map.entry("health-infection-detected", "detected"),
                Map.entry("health-infection-not-detected", "not detected"),
                Map.entry("health-feed-self", "Your hunger has been reset."),
                Map.entry("health-feed-target", "Reset hunger for {0}."),
                Map.entry("health-heal-self", "Your wounds have been healed."),
                Map.entry("health-heal-target", "Healed {0}."),
                Map.entry("health-extinguish-self", "You are no longer burning."),
                Map.entry("health-extinguish-target", "Extinguished {0}."),
                Map.entry("health-burn", "Ignited {0}."),
                Map.entry("health-kill", "Killed {0}."),
                Map.entry("health-suicide-success", "You have ended your life."),
                Map.entry("health-target-dead", "{0} is dead and cannot be targeted.")
        );
    }

    private static String feed(CommandBook book, CommandContext context) {
        TargetResult result = resolveTarget(book, context, FEED, OPTIONAL_TARGET);
        if (result.error() != null) {
            return result.error();
        }

        IsoPlayer target = result.player();
        target.getStats().reset(CharacterStat.HUNGER);
        INetworkPacket.send(target, PacketTypes.PacketType.SyncPlayerStats, target,
                SyncPlayerStatsPacket.getBitMaskForStat(CharacterStat.HUNGER));
        return selfOrTargetReply(book, context, target, "health-feed-self", "health-feed-target");
    }

    private static String heal(CommandBook book, CommandContext context) {
        TargetResult result = resolveTarget(book, context, HEAL, OPTIONAL_TARGET);
        if (result.error() != null) {
            return result.error();
        }

        IsoPlayer target = result.player();
        target.getBodyDamage().RestoreToFullHealth();
        target.getNetworkCharacterAI().syncDamage();
        target.getNetworkCharacterAI().syncStats();
        return selfOrTargetReply(book, context, target, "health-heal-self", "health-heal-target");
    }

    private static String infection(CommandBook book, CommandContext context) {
        TargetResult result = resolveTarget(book, context, INFECTION, OPTIONAL_TARGET);
        if (result.error() != null) {
            return result.error();
        }

        IsoPlayer target = result.player();
        if (target != context.player() && !book.allowed(context, PERMISSION_INFECTION_OTHERS)) {
            return book.text("denied");
        }

        boolean infected = isKnoxInfected(target);
        float percent = target.getStats().get(CharacterStat.ZOMBIE_INFECTION);
        Object status = book.fragment(infected
                ? "health-infection-detected"
                : "health-infection-not-detected");
        return target == context.player()
                ? book.text("health-infection-self", status, infectionPercent(percent))
                : book.text("health-infection-target", nameOf(target), status,
                        infectionPercent(percent));
    }

    private static String cure(CommandBook book, CommandContext context) {
        TargetResult result = resolveTarget(book, context, CURE, OPTIONAL_TARGET);
        if (result.error() != null) {
            return result.error();
        }

        IsoPlayer target = result.player();
        if (target != context.player() && !book.allowed(context, PERMISSION_CURE_OTHERS)) {
            return book.text("denied");
        }
        if (!isKnoxInfected(target)) {
            return target == context.player()
                    ? book.text("health-cure-none-self")
                    : book.text("health-cure-none-target", nameOf(target));
        }

        BodyDamage damage = target.getBodyDamage();
        List<BodyPart> curedParts = new ArrayList<>();
        for (BodyPart part : damage.getBodyParts()) {
            if (part.IsInfected()) {
                part.SetInfected(false);
                curedParts.add(part);
            }
        }
        damage.setInfected(false);
        damage.setInfectionTime(-1.0f);
        damage.setInfectionMortalityDuration(-1.0f);
        target.getStats().reset(CharacterStat.ZOMBIE_INFECTION);

        for (BodyPart part : curedParts) {
            INetworkPacket.send(target, PacketTypes.PacketType.BodyPartSync, part,
                    BodyPartSyncPacket.BD_IsInfected);
        }
        GameServer.sendSyncPlayerFields(target, SyncPlayerFieldsPacket.PF_BodyDamage);
        INetworkPacket.send(target, PacketTypes.PacketType.SyncPlayerStats, target,
                SyncPlayerStatsPacket.getBitMaskForStat(CharacterStat.ZOMBIE_INFECTION));

        return target == context.player()
                ? book.text("health-cure-self")
                : book.text("health-cure-target", nameOf(target));
    }

    private static String extinguish(CommandBook book, CommandContext context) {
        TargetResult result = resolveTarget(book, context, EXTINGUISH, OPTIONAL_TARGET);
        if (result.error() != null) {
            return result.error();
        }

        IsoPlayer target = result.player();
        target.StopBurning();
        target.sendObjectChange(IsoObjectChange.STOP_BURNING);
        return selfOrTargetReply(
                book, context, target, "health-extinguish-self", "health-extinguish-target"
        );
    }

    private static String burn(CommandBook book, CommandContext context) {
        TargetResult result = resolveTarget(book, context, BURN, REQUIRED_TARGET);
        if (result.error() != null) {
            return result.error();
        }

        IsoPlayer target = result.player();
        target.SetOnFire();
        target.getNetworkCharacterAI().syncDamage();
        return book.text("health-burn", nameOf(target));
    }

    private static String kill(CommandBook book, CommandContext context) {
        TargetResult result = resolveTarget(book, context, KILL, REQUIRED_TARGET);
        if (result.error() != null) {
            return result.error();
        }

        IsoPlayer target = result.player();
        target.Kill(null, false);
        target.die();
        return book.text("health-kill", nameOf(target));
    }

    private static String suicide(CommandBook book, CommandContext context) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        if (!isSuicideArgumentFree(context)) {
            return book.usage(SUICIDE);
        }
        if (player.isDead()) {
            return book.text("health-target-dead", nameOf(player));
        }

        player.Kill(null, false);
        player.die();
        return book.text("health-suicide-success");
    }

    private static boolean isKnoxInfected(IsoPlayer player) {
        BodyDamage damage = player.getBodyDamage();
        return isKnoxInfected(damage.isInfected(), hasInfectedBodyPart(damage));
    }

    /**
     * Combines the body damage flag and the body part flags into the Knox infection state.
     *
     * @param bodyDamageInfected whether the body damage flag is set
     * @param bodyPartInfected   whether at least one body part is infected
     * @return {@code true} when either source reports the Knox infection
     */
    static boolean isKnoxInfected(boolean bodyDamageInfected, boolean bodyPartInfected) {
        return bodyDamageInfected || bodyPartInfected;
    }

    private static boolean hasInfectedBodyPart(BodyDamage damage) {
        for (BodyPart part : damage.getBodyParts()) {
            if (part.IsInfected()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Formats the Knox infection level taken from the zombie infection stat.
     *
     * @param percent infection level in the {@code 0} to {@code 100} range
     * @return infection level with one decimal place
     */
    static String infectionPercent(float percent) {
        return String.format(Locale.ROOT, "%.1f", percent);
    }

    private static TargetResult resolveTarget(
            CommandBook book, CommandContext context, String command, boolean targetRequired
    ) {
        TargetRequest request = parseTarget(context, targetRequired);
        if (request.mode() == TargetMode.INVALID) {
            return TargetResult.error(book.usage(command));
        }

        IsoPlayer target;
        if (request.mode() == TargetMode.SELF) {
            target = context.player();
            if (target == null) {
                return TargetResult.error(book.text("player-only"));
            }
        } else {
            target = Accounts.online(request.username()).orElse(null);
            if (target == null) {
                return TargetResult.error(book.text("not-found", request.username()));
            }
        }

        if (target.isDead()) {
            return TargetResult.error(book.text("health-target-dead", nameOf(target)));
        }
        return TargetResult.ok(target);
    }

    /**
     * Parses the target argument of a command.
     *
     * @param context        execution context holding the positional arguments
     * @param targetRequired whether an explicit username must be supplied
     * @return parsed target request, or an invalid request when the arguments are unusable
     */
    static TargetRequest parseTarget(CommandContext context, boolean targetRequired) {
        if (context.length() == 0) {
            return targetRequired ? TargetRequest.invalid() : TargetRequest.self();
        }
        if (context.length() > 1) {
            return TargetRequest.invalid();
        }

        String username = context.getString(0, "").strip();
        return username.isEmpty() ? TargetRequest.invalid() : TargetRequest.named(username);
    }

    /**
     * Checks whether the suicide command was invoked without arguments.
     *
     * @param context execution context holding the positional arguments
     * @return {@code true} when no arguments were supplied
     */
    static boolean isSuicideArgumentFree(CommandContext context) {
        return context.length() == 0;
    }

    private static String selfOrTargetReply(
            CommandBook book, CommandContext context, IsoPlayer target, String selfKey, String targetKey
    ) {
        return target == context.player()
                ? book.text(selfKey)
                : book.text(targetKey, nameOf(target));
    }

    private static String nameOf(IsoPlayer player) {
        String username = player.getUsername();
        return username == null || username.isBlank() ? UNKNOWN_PLAYER : username;
    }

    /**
     * How the optional target argument of a command should be interpreted.
     */
    enum TargetMode {
        /**
         * No username was supplied, so the sender is used.
         */
        SELF,

        /**
         * A username was supplied and must be resolved on the server.
         */
        NAMED,

        /**
         * The arguments are malformed and the command must be rejected.
         */
        INVALID
    }

    /**
     * Result of parsing the optional target argument.
     *
     * @param mode     interpretation of the argument
     * @param username resolved username, or {@code null} when the sender is used or arguments are invalid
     */
    record TargetRequest(TargetMode mode, String username) {

        static TargetRequest self() {
            return new TargetRequest(TargetMode.SELF, null);
        }

        static TargetRequest named(String username) {
            return new TargetRequest(TargetMode.NAMED, username);
        }

        static TargetRequest invalid() {
            return new TargetRequest(TargetMode.INVALID, null);
        }
    }

    /**
     * Outcome of resolving a command target.
     *
     * @param player resolved online player, or {@code null} when resolution failed
     * @param error  reply to send when resolution failed, or {@code null} on success
     */
    private record TargetResult(IsoPlayer player, String error) {

        static TargetResult ok(IsoPlayer player) {
            return new TargetResult(player, null);
        }

        static TargetResult error(String message) {
            return new TargetResult(null, message);
        }
    }
}
