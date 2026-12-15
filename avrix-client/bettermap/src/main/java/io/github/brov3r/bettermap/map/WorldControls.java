package io.github.brov3r.bettermap.map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.GameTime;
import zombie.Lua.LuaManager;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.network.GameClient;
import zombie.ui.SpeedControls;
import zombie.ui.UIManager;

/**
 * Applies and restores the game-side side effects of an open full-screen world map.
 */
final class WorldControls {
    private static final Logger LOGGER = LoggerFactory.getLogger(WorldControls.class);

    private boolean active;
    private IsoPlayer[] players = new IsoPlayer[0];
    private boolean[] previousBlocked = new boolean[0];
    private int playerCount;
    private boolean paused;
    private SpeedControls pauseControls;
    private int previousSpeed;
    private float previousMultiplier = 1.0f;

    /**
     * Blocks movement for active local players and pauses the single-player game when configured
     * and it is not paused already.
     */
    void enable() {
        if (active) {
            return;
        }
        active = true;
        IsoPlayer[] all = IsoPlayer.players;
        int limit = Math.min(IsoPlayer.numPlayers, all.length);
        players = new IsoPlayer[all.length];
        previousBlocked = new boolean[all.length];
        playerCount = 0;
        for (int i = 0; i < limit; i++) {
            IsoPlayer player = all[i];
            if (player == null || player.isDead()) {
                continue;
            }
            boolean wasBlocked;
            try {
                wasBlocked = player.isBlockMovement();
                player.setBlockMovement(true);
            } catch (RuntimeException exception) {
                LOGGER.error("Failed to block movement for a local player while the map is open", exception);
                continue;
            }
            players[playerCount] = player;
            previousBlocked[playerCount] = wasBlocked;
            playerCount++;
        }
        SpeedControls speedControls = UIManager.getSpeedControls();
        if (!GameClient.client && Core.getInstance() != null
                && Core.getInstance().getOptionMapViewPause()
                && speedControls != null && !speedControls.isPaused()) {
            GameTime gameTime = GameTime.getInstance();
            previousSpeed = speedControls.getCurrentGameSpeed();
            if (gameTime != null) {
                float perObjectMultiplier = gameTime.perObjectMultiplier;
                if (Float.isFinite(perObjectMultiplier) && perObjectMultiplier > 0.0f) {
                    // getTrueMultiplier() includes the timed-action per-object multiplier,
                    // so divide it out to keep the raw multiplier.
                    previousMultiplier = gameTime.getTrueMultiplier() / perObjectMultiplier;
                } else {
                    previousMultiplier = 1.0f;
                }
            } else {
                previousMultiplier = 1.0f;
            }
            pauseControls = speedControls;
            paused = true;
            try {
                LuaManager.GlobalObject.setGameSpeed(0);
            } catch (RuntimeException exception) {
                paused = false;
                pauseControls = null;
                LOGGER.error("Failed to pause the game while the map is open", exception);
            }
        }
    }

    /**
     * Restores movement blocking and, if the game is still paused by this instance, the game speed
     * and multiplier saved when the map was opened.
     */
    void restore() {
        if (!active) {
            return;
        }
        active = false;
        for (int i = 0; i < playerCount; i++) {
            IsoPlayer player = players[i];
            if (player == null) {
                continue;
            }
            try {
                player.setBlockMovement(previousBlocked[i]);
            } catch (RuntimeException exception) {
                LOGGER.error("Failed to restore movement blocking for a local player", exception);
            }
        }
        players = new IsoPlayer[0];
        previousBlocked = new boolean[0];
        playerCount = 0;
        if (paused) {
            paused = false;
            SpeedControls controls = pauseControls;
            pauseControls = null;
            if (controls != null && UIManager.getSpeedControls() == controls && controls.isPaused()) {
                try {
                    LuaManager.GlobalObject.setGameSpeed(previousSpeed);
                    GameTime gameTime = GameTime.getInstance();
                    if (gameTime != null) {
                        gameTime.setMultiplier(previousMultiplier);
                    }
                    controls.SetCorrectIconStates();
                } catch (RuntimeException exception) {
                    LOGGER.error("Failed to restore the game speed after closing the map", exception);
                }
            }
            previousMultiplier = 1.0f;
        }
    }
}
