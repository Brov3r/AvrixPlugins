package com.avrix.api.commands;

import com.avrix.api.permissions.ExtendedRole;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.MockedStatic;
import zombie.characters.IsoPlayer;
import zombie.core.Translator;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * Verifies that command lookups rebuild descriptor text and live permissions instead of caching them.
 */
class CommandLookupRefreshTest {

    private static final String PRIMARY_NAME = "lookuprefresh";
    private static final String ALIAS = "lookuprefreshalias";
    private static final String PREFIX = "!";
    private static final String PRIMARY_KEY = PREFIX + PRIMARY_NAME;
    private static final String ALIAS_KEY = PREFIX + ALIAS;
    private static final String PERMISSION = "avrix.commands.lookuprefresh";
    private static final String DESCRIPTION_KEY = "UI_AvrixLookupRefreshDescription";
    private static final String USAGE_KEY = "UI_AvrixLookupRefreshUsage";
    private static final String DESCRIPTION_TEXT = "Refreshed description";
    private static final String USAGE_TEXT = "Refreshed usage";
    private static final String RESULT = "refreshed";

    @Test
    void refreshesDescriptorTextAndPermissionsWithoutChangingRetainedSnapshots() {
        Object owner = new Object();
        ExtendedRole role = new ExtendedRole("lookup-refresh-role");
        IsoPlayer player = mock(IsoPlayer.class);
        when(player.getUsername()).thenReturn("lookup-refresh-player");
        when(player.getRole()).thenReturn(role);
        CommandSource source = new CommandSource(
                CommandSource.Type.PLAYER, "lookup-refresh-player", player, null, "test");
        CommandMetadata metadata = CommandMetadata.builder()
                .name(PRIMARY_NAME)
                .prefix(PREFIX)
                .aliases(ALIAS)
                .description(DESCRIPTION_KEY)
                .usage(USAGE_KEY)
                .permission(PERMISSION)
                .build();
        Map<String, String> texts = new HashMap<>();

        try (MockedStatic<Translator> translations = mockStatic(Translator.class, invocation -> {
            if ("getTextOrNull".equals(invocation.getMethod().getName())) {
                return texts.get(invocation.<String>getArgument(0));
            }
            return Answers.RETURNS_DEFAULTS.answer(invocation);
        })) {
            try {
                CommandManager.register(owner, context -> RESULT, metadata);

                CommandDescriptor beforePrimary = CommandManager.getDescriptors().get(PRIMARY_KEY);
                CommandDescriptor beforeAlias = CommandManager.getDescriptor(ALIAS_KEY);
                assertThat(beforePrimary).isNotNull();
                assertThat(beforeAlias).isNotNull();
                assertThat(beforePrimary.description()).isEqualTo(DESCRIPTION_KEY);
                assertThat(beforePrimary.usage()).isEqualTo(USAGE_KEY);
                assertThat(beforeAlias.description()).isEqualTo(DESCRIPTION_KEY);
                assertThat(beforeAlias.usage()).isEqualTo(USAGE_KEY);

                assertThat(CommandManager.canExecute(beforePrimary, source)).isFalse();
                assertThat(CommandManager.dispatchCommand(PRIMARY_KEY, source))
                        .isEqualTo(CommandMessages.noPermission());

                role.addPermission(PERMISSION);
                assertThat(CommandManager.canExecute(beforePrimary, source)).isTrue();
                assertThat(CommandManager.dispatchCommand(PRIMARY_KEY, source)).isEqualTo(RESULT);

                role.removePermission(PERMISSION);
                assertThat(CommandManager.canExecute(beforePrimary, source)).isFalse();
                assertThat(CommandManager.dispatchCommand(PRIMARY_KEY, source))
                        .isEqualTo(CommandMessages.noPermission());

                texts.put(DESCRIPTION_KEY, DESCRIPTION_TEXT);
                texts.put(USAGE_KEY, USAGE_TEXT);

                CommandDescriptor refreshedPrimary = CommandManager.getDescriptors().get(PRIMARY_KEY);
                CommandDescriptor refreshedAlias = CommandManager.getDescriptor(ALIAS_KEY);
                assertThat(refreshedPrimary).isNotNull();
                assertThat(refreshedPrimary.description()).isEqualTo(DESCRIPTION_TEXT);
                assertThat(refreshedPrimary.usage()).isEqualTo(USAGE_TEXT);
                assertThat(refreshedAlias).isNotNull();
                assertThat(refreshedAlias.description()).isEqualTo(DESCRIPTION_TEXT);
                assertThat(refreshedAlias.usage()).isEqualTo(USAGE_TEXT);

                assertThat(beforePrimary.description()).isEqualTo(DESCRIPTION_KEY);
                assertThat(beforePrimary.usage()).isEqualTo(USAGE_KEY);
                assertThat(beforeAlias.description()).isEqualTo(DESCRIPTION_KEY);
                assertThat(beforeAlias.usage()).isEqualTo(USAGE_KEY);
            } finally {
                CommandManager.unregisterAll(owner);
            }
        }
    }
}
