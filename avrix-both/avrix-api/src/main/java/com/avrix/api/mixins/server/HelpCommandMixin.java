package com.avrix.api.mixins.server;

import com.avrix.api.commands.CommandDescriptor;
import com.avrix.api.commands.CommandManager;
import com.avrix.api.commands.CommandSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import zombie.commands.CommandBase;
import zombie.commands.serverCommands.HelpCommand;
import zombie.core.raknet.UdpConnection;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Mixin that adds registered Avrix commands to the native {@code /help} output.
 * <p>
 * Only commands that the requesting source may execute are shown, so player help output
 * respects command scopes, permissions, and capabilities.
 */
@Mixin(HelpCommand.class)
public class HelpCommandMixin {

    /**
     * Prevents instantiation of the mixin class.
     */
    private HelpCommandMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Appends Avrix commands to the native help output or replaces an unknown-command result.
     *
     * @param callback injection callback carrying the native help text
     */
    @Inject(
            method = "Command()Ljava/lang/String;",
            at = @At("RETURN"),
            cancellable = true
    )
    private void appendAvrixCommands(CallbackInfoReturnable<String> callback) {
        UdpConnection connection = ((CommandBaseAccessor) (Object) this).getAvrixConnection();
        CommandSource source = connection == null
                ? CommandSource.serverConsole()
                : CommandSource.of(connection);
        String lineSeparator = connection == null ? "\n" : " <LINE> ";
        String argument = ((CommandBase) (Object) this).getCommandArg(0);
        String original = callback.getReturnValue();

        if (argument != null) {
            String extra = describeCommands(argument, source, lineSeparator);
            if (extra.isEmpty()) {
                return;
            }
            if (original != null && original.startsWith("Unknown command /")) {
                callback.setReturnValue(extra);
            } else {
                callback.setReturnValue((original != null ? original : "") + extra);
            }
            return;
        }

        String extra = listCommands(source, lineSeparator);
        if (!extra.isEmpty()) {
            callback.setReturnValue((original != null ? original : "") + extra);
        }
    }

    private static String listCommands(CommandSource source, String lineSeparator) {
        List<CommandDescriptor> descriptors = new ArrayList<>();
        for (CommandDescriptor descriptor : CommandManager.getDescriptors().values()) {
            if (CommandManager.canExecute(descriptor, source)) {
                descriptors.add(descriptor);
            }
        }
        if (descriptors.isEmpty()) {
            return "";
        }

        StringBuilder result = new StringBuilder();
        result.append(lineSeparator).append("Custom server commands:");
        for (CommandDescriptor descriptor : descriptors) {
            result.append(lineSeparator)
                    .append("* ")
                    .append(label(descriptor))
                    .append(" : ")
                    .append(describe(descriptor));
        }
        return result.toString();
    }

    private static String describeCommands(String name, CommandSource source, String lineSeparator) {
        String normalized = name.strip().toLowerCase(Locale.ROOT);
        String typedPrefix = CommandManager.getLeadingPrefix(normalized);
        String trigger = typedPrefix != null
                ? normalized.substring(typedPrefix.length()).stripLeading()
                : normalized;

        List<CommandDescriptor> matches = new ArrayList<>();
        for (CommandDescriptor descriptor : CommandManager.getDescriptors().values()) {
            if (typedPrefix != null && !typedPrefix.equals(descriptor.prefix())) {
                continue;
            }
            if (!descriptor.name().equalsIgnoreCase(trigger) && !descriptor.aliases().contains(trigger)) {
                continue;
            }
            if (CommandManager.canExecute(descriptor, source)) {
                matches.add(descriptor);
            }
        }
        if (matches.isEmpty()) {
            return "";
        }

        StringBuilder result = new StringBuilder();
        result.append(lineSeparator).append("Custom server commands:");
        for (CommandDescriptor descriptor : matches) {
            result.append(lineSeparator)
                    .append("* ")
                    .append(label(descriptor))
                    .append(" : ")
                    .append(describe(descriptor));
            if (!descriptor.usage().isBlank()) {
                result.append(" — ").append(descriptor.usage());
            }
        }
        return result.toString();
    }

    private static String label(CommandDescriptor descriptor) {
        return CommandManager.DEFAULT_PREFIX.equals(descriptor.prefix())
                ? descriptor.name()
                : descriptor.prefix() + descriptor.name();
    }

    private static String describe(CommandDescriptor descriptor) {
        return descriptor.description().isBlank() ? descriptor.usage() : descriptor.description();
    }
}
