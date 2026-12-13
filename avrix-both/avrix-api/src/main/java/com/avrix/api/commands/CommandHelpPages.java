package com.avrix.api.commands;

import com.avrix.api.permissions.PermissionsManager;
import zombie.characters.Role;
import zombie.characters.Roles;
import zombie.commands.CommandBase;
import zombie.commands.CommandHelp;
import zombie.commands.CommandName;
import zombie.commands.RequiredCapability;
import zombie.core.raknet.UdpConnection;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Renders paginated {@code /help} output for native and registered Avrix commands.
 * <p>
 * Native commands come first in command-name order, followed by authorized Avrix commands in the
 * order of the raw cached descriptor snapshot. A page contains at most ten entries. Permission
 * checks are evaluated on every call; native help and Avrix descriptions are translated only for
 * the selected page.
 */
public final class CommandHelpPages {

    private static final int PAGE_SIZE = 10;
    private static final String CONSOLE_SEPARATOR = "\n";
    private static final String CHAT_SEPARATOR = " <LINE> ";
    private static final String PAGE_ERROR_PREFIX = "Page must be between 1 and ";

    /**
     * Prevents instantiation of the static help formatter.
     *
     * @throws UnsupportedOperationException always
     */
    private CommandHelpPages() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Renders one help page using the current native command catalog and Avrix registry.
     * <p>
     * A {@code null} argument selects page one; an argument made only of ASCII digits selects that
     * page. A named help target returns {@code null} so the native targeted help path remains intact.
     * A zero, overflowing or out-of-range page returns a descriptive range message instead of throwing.
     * Each call re-evaluates Avrix visibility and translates only the selected page.
     *
     * @param argument page argument, or a named help target; {@code null} for the first page
     * @param source   command issuer, or {@code null} for console behavior
     * @return rendered page, range error, or {@code null} for a named help target
     */
    public static String render(String argument, CommandSource source) {
        return render(argument, source, Arrays.asList(CommandBase.getSubClasses()));
    }

    /**
     * Renders one help page using the supplied native command types.
     * <p>
     * This overload lets tests replace the native command catalog while keeping the live Avrix
     * registry and source checks. The native list is read as supplied; duplicate command names are
     * rendered once.
     *
     * @param argument       page argument, or a named help target; {@code null} for the first page
     * @param source         command issuer, or {@code null} for console behavior
     * @param nativeCommands native command types to include
     * @return rendered page, range error, or {@code null} for a named help target
     * @throws NullPointerException if {@code nativeCommands} is null
     */
    static String render(String argument, CommandSource source, List<Class<?>> nativeCommands) {
        Objects.requireNonNull(nativeCommands, "nativeCommands");
        if (argument != null && !isPageNumber(argument)) {
            return null;
        }

        CommandSource effectiveSource = source == null ? CommandSource.serverConsole() : source;
        long requested = argument == null ? 1L : parsePage(argument);
        long pageForOffset = requested < 1L || requested == Long.MAX_VALUE ? 1L : requested;
        int page = (int) Math.min(pageForOffset, Integer.MAX_VALUE);
        long offset = (long) (page - 1L) * PAGE_SIZE;

        List<NativeEntry> natives = nativeEntries(effectiveSource, nativeCommands);
        int total = natives.size();
        List<CommandDescriptor> pageEntries = new ArrayList<>(PAGE_SIZE);
        for (CommandDescriptor descriptor : CommandManager.helpDescriptors()) {
            if (!CommandManager.canExecute(descriptor, effectiveSource)) {
                continue;
            }
            if (total >= offset && total < offset + PAGE_SIZE) {
                pageEntries.add(descriptor);
            }
            total++;
        }

        int totalPages = Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
        if (requested < 1L || requested > totalPages) {
            return PAGE_ERROR_PREFIX + totalPages + ".";
        }

        String separator = effectiveSource.isConsole() ? CONSOLE_SEPARATOR : CHAT_SEPARATOR;
        StringBuilder result = new StringBuilder("Commands (page ")
                .append(page)
                .append('/')
                .append(totalPages)
                .append(')');
        int nativeTo = (int) Math.min(offset + PAGE_SIZE, natives.size());
        for (int index = (int) Math.min(offset, natives.size()); index < nativeTo; index++) {
            NativeEntry entry = natives.get(index);
            String help = CommandBase.getHelp(entry.type());
            result.append(separator)
                    .append("* /")
                    .append(entry.name())
                    .append(" : ")
                    .append(help == null ? "" : help);
        }
        for (CommandDescriptor descriptor : pageEntries) {
            String description = CommandManager.helpDescription(descriptor);
            result.append(separator)
                    .append("* ")
                    .append(label(descriptor))
                    .append(" : ")
                    .append(description == null ? "" : description);
        }
        if (page < totalPages) {
            result.append(separator).append("/help ").append(page + 1);
        }
        return result.toString();
    }

    /**
     * Checks whether the whole argument is a non-empty sequence of ASCII digits.
     *
     * @param argument candidate page argument
     * @return {@code true} when every character is {@code 0} through {@code 9}
     */
    static boolean isPageNumber(String argument) {
        if (argument == null || argument.isEmpty()) {
            return false;
        }
        for (int index = 0; index < argument.length(); index++) {
            char character = argument.charAt(index);
            if (character < '0' || character > '9') {
                return false;
            }
        }
        return true;
    }

    private static List<NativeEntry> nativeEntries(CommandSource source, List<Class<?>> nativeCommands) {
        List<NativeEntry> entries = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Class<?> type : nativeCommands) {
            if (type == null || CommandBase.isDisabled(type)
                    || type.getAnnotation(CommandHelp.class) == null
                    || type.getAnnotationsByType(CommandName.class).length == 0) {
                continue;
            }
            String name = CommandBase.getCommandName(type);
            if (name == null || name.isBlank() || !nativeAvailable(type, source)
                    || CommandManager.isCommandRegistered("/" + name)) {
                continue;
            }
            if (seen.add(normalize(name))) {
                entries.add(new NativeEntry(name, type));
            }
        }
        entries.sort(Comparator.comparing(NativeEntry::name, String.CASE_INSENSITIVE_ORDER));
        return entries;
    }

    private static boolean nativeAvailable(Class<?> type, CommandSource source) {
        if (!source.isPlayer()) {
            return true;
        }
        UdpConnection connection = source.connection();
        Role role;
        if (connection != null) {
            role = connection.isCoopHost ? Roles.getDefaultForAdmin() : connection.getRole();
        } else if (source.player() != null) {
            role = source.player().getRole();
        } else {
            return false;
        }
        for (RequiredCapability required : type.getAnnotationsByType(RequiredCapability.class)) {
            if (PermissionsManager.hasCapability(role, required.requiredCapability())) {
                return true;
            }
        }
        return false;
    }

    private static String label(CommandDescriptor descriptor) {
        return descriptor.prefix() + descriptor.name();
    }

    private static String normalize(String value) {
        return value.toLowerCase(Locale.ROOT);
    }

    private static long parsePage(String digits) {
        long value = 0L;
        for (int index = 0; index < digits.length(); index++) {
            int digit = digits.charAt(index) - '0';
            if (value > (Long.MAX_VALUE - digit) / 10L) {
                return Long.MAX_VALUE;
            }
            value = value * 10L + digit;
        }
        return value;
    }

    private record NativeEntry(String name, Class<?> type) {
    }
}
