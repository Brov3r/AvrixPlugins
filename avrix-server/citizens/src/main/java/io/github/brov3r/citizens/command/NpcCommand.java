package io.github.brov3r.citizens.command;

import com.avrix.api.commands.Command;
import com.avrix.api.commands.CommandContext;
import com.avrix.api.commands.CommandInfo;
import com.avrix.api.commands.CommandScope;
import io.github.brov3r.citizens.npc.Citizen;
import io.github.brov3r.citizens.npc.CitizenService;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;

import java.util.Locale;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Handles the {@code /npc} command for managing server-side citizens.
 * <p>
 * Arguments are validated by {@link Arguments}. The command requires the {@link Capability#RolesWrite}
 * capability for in-game players and can also be executed from the server console or RCON.
 */
@CommandInfo(
        name = "npc",
        scope = CommandScope.BOTH,
        capability = {Capability.RolesWrite},
        description = "Manages server-side citizens.",
        usage = "/npc <create|info|list|come|move|stop|zombies|mortal|face|remove|help> ..."
)
public final class NpcCommand implements Command {

    private static final String NOT_READY = "Citizens is not ready.";
    private static final String PLAYER_REQUIRED = "This command must be run by an in-game player.";
    private static final String HELP = "Citizens commands: /npc create <name> <male|female> "
            + "[clothes=Base.Item,Base.Other] [hand=Base.Item OR weapon=Base.Item (mutually exclusive)] "
            + "[zombies=true|false] [mortal=true|false] [loot=Base.Item,Base.Other] | "
            + "/npc info <name> | /npc list [page] | /npc come <name> | "
            + "/npc move <name> <walk|run|sneak|auto> | /npc stop <name> | "
            + "/npc zombies <name> <on|off> | /npc mortal <name> <on|off> | "
            + "/npc face <name> <n|ne|e|se|s|sw|w|nw|me|x y> | /npc remove <name> | /npc help";

    private final Supplier<CitizenService> service;

    /**
     * Creates a command that resolves the citizen service lazily for each invocation.
     *
     * @param service supplier of the current citizen service, which may return {@code null}
     *                while the plugin is not ready
     * @throws NullPointerException if {@code service} is null
     */
    public NpcCommand(Supplier<CitizenService> service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    /**
     * Executes the {@code /npc} command for the given context.
     *
     * @param context execution context containing the sender and parsed command arguments
     * @return a user-facing result or error message, never {@code null}
     */
    @Override
    public String execute(CommandContext context) {
        CitizenService citizenService = service.get();
        if (citizenService == null) {
            return NOT_READY;
        }
        String[] args = context.args();
        if (args.length == 0) {
            return HELP;
        }
        String subcommand = args[0] == null ? "" : args[0].toLowerCase(Locale.ROOT);
        try {
            return switch (subcommand) {
                case "create" -> create(citizenService, context, Arguments.parseCreate(args));
                case "info" -> citizenService.info(Arguments.parseInfo(args));
                case "list" -> citizenService.list(Arguments.parseList(args));
                case "come" -> come(citizenService, context, Arguments.parseCome(args));
                case "move" -> {
                    Arguments.Move parsed = Arguments.parseMove(args);
                    yield citizenService.move(parsed.name(), parsed.gait());
                }
                case "stop" -> citizenService.stop(Arguments.parseStop(args));
                case "zombies" -> {
                    Arguments.Toggle parsed = Arguments.parseZombies(args);
                    yield citizenService.zombies(parsed.name(), parsed.enabled());
                }
                case "mortal" -> {
                    Arguments.Toggle parsed = Arguments.parseMortal(args);
                    yield citizenService.mortal(parsed.name(), parsed.enabled());
                }
                case "face" -> face(citizenService, context, Arguments.parseFace(args));
                case "remove" -> citizenService.remove(Arguments.parseRemove(args));
                case "help" -> {
                    Arguments.parseHelp(args);
                    yield HELP;
                }
                default -> "Unknown subcommand '" + args[0] + "'. Use /npc help for the command list.";
            };
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
    }

    private static String create(CitizenService service, CommandContext context, Arguments.Create parsed) {
        IsoPlayer sender = context.getPlayer().orElse(null);
        if (sender == null) {
            return PLAYER_REQUIRED;
        }
        return service.create(sender, parsed.name(), parsed.female(), parsed.clothing(), parsed.hand(),
                parsed.zombieVisible(), parsed.mortal(), parsed.loot());
    }

    private static String come(CitizenService service, CommandContext context, String name) {
        IsoPlayer sender = context.getPlayer().orElse(null);
        if (sender == null) {
            return PLAYER_REQUIRED;
        }
        return service.come(sender, name);
    }

    private static String face(CitizenService service, CommandContext context, Arguments.Face parsed) {
        return switch (parsed.kind()) {
            case DIRECTION -> service.face(parsed.name(), parsed.angle());
            case ME -> {
                IsoPlayer sender = context.getPlayer().orElse(null);
                if (sender == null) {
                    yield PLAYER_REQUIRED;
                }
                yield faceTowards(service, parsed.name(), sender.getX(), sender.getY());
            }
            case POINT -> faceTowards(service, parsed.name(), parsed.x(), parsed.y());
        };
    }

    private static String faceTowards(CitizenService service, String name, float x, float y) {
        Citizen citizen = service.find(name);
        if (citizen == null) {
            return "Citizen '" + name + "' was not found.";
        }
        return service.face(name, Arguments.angleTo(citizen.x(), citizen.y(), x, y));
    }
}
