package io.github.brov3r.richmessages.mixins;

/**
 * Small state bridge between the plugin lifecycle and mixins.
 */
public final class MixinState {
    private static volatile boolean vanillaMotdDisabled;

    private MixinState() {
        throw new UnsupportedOperationException("Static state holder cannot be instantiated");
    }

    /**
     * Checks whether the vanilla server welcome message should be hidden.
     *
     * @return {@code true} when the custom MOTD replaces the vanilla welcome message
     */
    public static boolean isVanillaMotdDisabled() {
        return vanillaMotdDisabled;
    }

    /**
     * Updates the vanilla welcome-message suppression flag.
     *
     * @param disabled whether the vanilla welcome message should be hidden
     */
    public static void setVanillaMotdDisabled(boolean disabled) {
        vanillaMotdDisabled = disabled;
    }
}
