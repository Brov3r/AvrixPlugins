package io.github.brov3r.citizens.command;

import com.avrix.api.commands.Command;
import com.avrix.api.commands.CommandContext;
import com.avrix.api.commands.CommandInfo;
import io.github.brov3r.citizens.Main;
import zombie.characters.IsoPlayer;
import zombie.core.raknet.UdpConnection;

/**
 * Handles the {@code /talk} command and its {@code /t} alias for citizen dialogue.
 */
@CommandInfo(
        name = "talk",
        aliases = {"t"},
        description = "Talks to nearby citizens.",
        usage = "/talk <message>"
)
public final class TalkCommand implements Command {

    private static final String PLAYER_REQUIRED = "This command must be run by an in-game player.";

    /**
     * Creates the talk command.
     */
    public TalkCommand() {
    }

    /**
     * Executes the {@code /talk} command for the given context.
     *
     * @param context execution context containing the sender, connection and arguments
     * @return private command response, never {@code null}
     */
    @Override
    public String execute(CommandContext context) {
        UdpConnection connection = context.connection();
        IsoPlayer player = context.player();
        if (connection == null || player == null) {
            return PLAYER_REQUIRED;
        }
        return Main.command(connection, player, context.joinArgs(0));
    }
}
