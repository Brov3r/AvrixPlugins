package io.github.brov3r.chatx.ui.message;

import com.lixui.geometry.Size;
import com.lixui.widget.LayoutConstraints;
import com.lixui.widget.control.Spacer;

/**
 * Flexible spacer that always measures as empty while absorbing the free space above chat rows.
 */
final class ChatBottomSpacer extends Spacer {

    /**
     * Creates a spacer that pushes the chat rows to the bottom of the viewport.
     */
    ChatBottomSpacer() {
        setGrow(1);
    }

    /**
     * Keeps the spacer out of the measured content height so it only occupies leftover space.
     *
     * @param constraints available and required dimensions
     * @return an empty size
     */
    @Override
    protected Size onMeasure(LayoutConstraints constraints) {
        return new Size(0, 0);
    }
}
