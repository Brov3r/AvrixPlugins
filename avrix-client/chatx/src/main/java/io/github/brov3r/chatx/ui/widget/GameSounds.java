package io.github.brov3r.chatx.ui.widget;

import zombie.SoundAssetManager;
import zombie.SoundManager;

/**
 * Plays the Project Zomboid UI sounds used by the vanilla interface.
 */
public final class GameSounds {

    private GameSounds() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Plays the standard button activation sound.
     */
    public static void click() {
        play(SoundAssetManager.UIActivateButton);
    }

    /**
     * Plays the check box toggle sound.
     */
    public static void toggleTickBox() {
        play(SoundAssetManager.UIToggleTickBox);
    }

    /**
     * Plays the combo box open sound.
     */
    public static void toggleComboBox() {
        play(SoundAssetManager.UIToggleComboBox);
    }

    /**
     * Plays the list item selection sound.
     */
    public static void selectListItem() {
        play(SoundAssetManager.UISelectListItem);
    }

    /**
     * Plays the tab activation sound.
     */
    public static void activateTab() {
        play(SoundAssetManager.UIActivateTab);
    }

    private static void play(String sound) {
        if (SoundManager.instance == null) {
            return;
        }
        try {
            SoundManager.instance.playUISound(sound);
        } catch (RuntimeException ignored) {
            // The UI emitter is not available during early menu states; the overlay must keep running.
        }
    }
}
