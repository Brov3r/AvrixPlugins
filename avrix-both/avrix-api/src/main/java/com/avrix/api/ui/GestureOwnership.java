package com.avrix.api.ui;

import java.util.BitSet;

/**
 * Keeps paired input events with the recipient of the initial press.
 */
final class GestureOwnership {
    private final BitSet overlay = new BitSet();
    private final BitSet game = new BitSet();

    void press(int code, boolean consumed) {
        if (code >= 0) {
            overlay.set(code, consumed);
            game.set(code, !consumed);
        }
    }

    boolean release(int code) {
        if (code < 0) {
            return false;
        }
        boolean consumed = overlay.get(code);
        overlay.clear(code);
        game.clear(code);
        return consumed;
    }

    boolean overlayOwns(int code) {
        return code >= 0 && overlay.get(code);
    }

    boolean hasOverlayGesture() {
        return !overlay.isEmpty();
    }

    boolean hasGameGesture() {
        return !game.isEmpty();
    }

    void clear() {
        overlay.clear();
        game.clear();
    }
}
