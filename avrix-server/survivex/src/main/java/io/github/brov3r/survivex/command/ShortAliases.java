package io.github.brov3r.survivex.command;

import com.avrix.api.commands.CommandManager;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Adds the short aliases to configuration files that still contain the previous default lists.
 * <p>
 * The migration runs only when the root {@code alias-version} key is absent and writes that key
 * afterwards. A list is extended only when it exactly matches the previous default aliases of its
 * command; manually changed lists and aliases reserved by the configuration, custom commands,
 * Avrix or vanilla are left untouched.
 */
final class ShortAliases {

    private static final String VERSION_NODE = "alias-version";

    private static final int VERSION = 1;
    private static final String CUSTOM_COMMANDS_NODE = "custom-commands";

    private static final Map<String, Defaults> DEFAULTS = Map.ofEntries(
            Map.entry("back", new Defaults(List.of("tback"), "b")),
            Map.entry("home", new Defaults(List.of("thome"), "h")),
            Map.entry("homes", new Defaults(List.of("myhomes"), "hs")),
            Map.entry("sethome", new Defaults(List.of("sethomepoint"), "seth")),
            Map.entry("delhome", new Defaults(List.of("delhomepoint"), "dh")),
            Map.entry("homeother", new Defaults(List.of(), "ho")),
            Map.entry("delhomeother", new Defaults(List.of(), "dho")),
            Map.entry("renamehome", new Defaults(List.of(), "rh")),
            Map.entry("spawn", new Defaults(List.of("tsp"), "sp")),
            Map.entry("setspawn", new Defaults(List.of("setspawnpoint"), "ssp")),
            Map.entry("delspawn", new Defaults(List.of("delspawnpoint"), "dsp")),
            Map.entry("warp", new Defaults(List.of("twarp"), "wp")),
            Map.entry("warpinfo", new Defaults(List.of(), "wpi")),
            Map.entry("setwarp", new Defaults(List.of("addwarp"), "sw")),
            Map.entry("delwarp", new Defaults(List.of("removewarp"), "dw")),
            Map.entry("tphere", new Defaults(List.of("bring"), "tph")),
            Map.entry("tpahere", new Defaults(List.of("callhere"), "tpah")),
            Map.entry("tpoffline", new Defaults(List.of(), "tpo")),
            Map.entry("lastdeath", new Defaults(List.of("deathpos"), "ld")),
            Map.entry("playtime", new Defaults(List.of("onlinehours"), "pt")),
            Map.entry("pstats", new Defaults(List.of("playerstats"), "ps")),
            Map.entry("vehicle", new Defaults(List.of(), "veh")),
            Map.entry("worldinfo", new Defaults(List.of(), "wi")),
            Map.entry("chunkinfo", new Defaults(List.of(), "chi")),
            Map.entry("banlist", new Defaults(List.of(), "bl")),
            Map.entry("mutelist", new Defaults(List.of(), "ml")),
            Map.entry("gaglist", new Defaults(List.of(), "gl")),
            Map.entry("resetcooldowns", new Defaults(List.of("resetcooldown"), "rcd")),
            Map.entry("resetkit", new Defaults(List.of("clearkituses"), "rk")),
            Map.entry("createkit", new Defaults(List.of("makekit"), "ck")),
            Map.entry("delkit", new Defaults(List.of("removekit"), "dk")),
            Map.entry("createpromo", new Defaults(List.of("promocreate", "addpromo"), "cpr")),
            Map.entry("delpromo", new Defaults(List.of("removepromo"), "dpr")),
            Map.entry("promoinfo", new Defaults(List.of("codeinfo"), "pi")),
            Map.entry("refstats", new Defaults(List.of("invites"), "rs"))
    );

    /**
     * Previous default aliases and the new short alias of one command.
     *
     * @param previousAliases aliases that the previous release generated
     * @param shortAlias      short alias appended when the list is untouched
     */
    private record Defaults(List<String> previousAliases, String shortAlias) {
    }

    /**
     * Prevents instantiation of the migration helper.
     *
     * @throws UnsupportedOperationException always
     */
    private ShortAliases() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Applies the migration once and records its version in the configuration tree.
     *
     * @param root raw root node of the plugin {@code config.yml}
     */
    static void migrate(CommentedConfigurationNode root) {
        CommentedConfigurationNode version = root.node(VERSION_NODE);
        if (!version.virtual()) {
            return;
        }
        Set<String> occupied = occupied(root);
        DEFAULTS.forEach((primary, defaults) -> migrateCommand(root, occupied, primary, defaults));
        version.raw(VERSION);
    }

    private static void migrateCommand(CommentedConfigurationNode root, Set<String> occupied,
                                       String primary, Defaults defaults) {
        CommentedConfigurationNode node = root.node(CommandSettings.COMMANDS_NODE, primary, "aliases");
        if (!(node.raw() instanceof List<?> values)) {
            return;
        }
        String shortAlias = defaults.shortAlias();
        if (!values.equals(defaults.previousAliases()) || occupied.contains(shortAlias)
                || CommandSettings.isVanillaCommand(shortAlias)) {
            return;
        }
        List<Object> updated = new ArrayList<>(values);
        updated.add(shortAlias);
        node.raw(updated);
        occupied.add(shortAlias);
    }

    private static Set<String> occupied(CommentedConfigurationNode root) {
        Set<String> occupied = new LinkedHashSet<>();
        collect(root.node(CommandSettings.COMMANDS_NODE), occupied);
        collect(root.node(CUSTOM_COMMANDS_NODE), occupied);
        CommandManager.getCommands().keySet().forEach(trigger -> add(occupied, trigger));
        return occupied;
    }

    private static void collect(CommentedConfigurationNode section, Set<String> occupied) {
        for (Map.Entry<Object, CommentedConfigurationNode> entry : section.childrenMap().entrySet()) {
            add(occupied, entry.getKey());
            CommentedConfigurationNode definition = entry.getValue();
            if (definition.isMap() && definition.node("aliases").raw() instanceof List<?> aliases) {
                aliases.forEach(alias -> add(occupied, alias));
            }
        }
    }

    private static void add(Set<String> occupied, Object trigger) {
        String value = normalize(trigger);
        if (!value.isEmpty()) {
            occupied.add(value);
        }
    }

    private static String normalize(Object value) {
        String text = value == null ? "" : String.valueOf(value).strip();
        if (text.startsWith("/")) {
            text = text.substring(1).stripLeading();
        }
        return text.toLowerCase(Locale.ROOT);
    }
}
