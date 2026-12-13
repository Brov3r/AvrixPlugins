package io.github.brov3r.chatx.ui.message;

import com.lixui.widget.IconSet;
import com.lixui.widget.UiContext;
import com.lixui.widget.Widget;
import com.lixui.widget.overlay.ContextMenu;
import io.github.brov3r.chatx.i18n.ChatLocale;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Builds the right-click actions for one open chat log.
 *
 * <p>Every open log owns one instance. The instance tracks the menu it last created so a newer
 * menu or window cleanup can close it. Clipboard writes go through the UI context captured when
 * the menu is built.
 */
final class MessageActions {
    private final Consumer<String> reply;
    private final BooleanSupplier canReply;
    private final Consumer<URI> openLink;
    private ContextMenu currentMenu;
    private Widget owner;

    /**
     * Creates the action controller for one open chat log without link opening.
     *
     * @param reply    consumer that starts a private reply, or {@code null} when replies are unavailable
     * @param canReply supplier that reports whether private replies are currently available
     */
    MessageActions(Consumer<String> reply, BooleanSupplier canReply) {
        this(reply, canReply, null);
    }

    /**
     * Creates the action controller for one open chat log.
     *
     * @param reply    consumer that starts a private reply, or {@code null} when replies are unavailable
     * @param canReply supplier that reports whether private replies are currently available
     * @param openLink consumer that opens a validated web link, or {@code null} when links cannot be opened
     */
    MessageActions(Consumer<String> reply, BooleanSupplier canReply, Consumer<URI> openLink) {
        this.reply = reply;
        this.canReply = Objects.requireNonNull(canReply, "canReply");
        this.openLink = openLink;
    }

    /**
     * Returns the private-reply target of a message.
     *
     * <p>System and radio messages never have a target. Player and admin messages target their
     * author, except an outgoing whisper that carries a recipient targets that recipient. Blank
     * names produce an empty target.
     *
     * @param message message to inspect
     * @return reply target, or an empty string when the message cannot be replied to
     */
    static String replyTarget(ChatEntry message) {
        Objects.requireNonNull(message, "message");
        if (!isPlayerMessage(message)) {
            return "";
        }
        String target = message.level() == ChatEntry.Level.WHISPER && !message.recipient().isBlank()
                ? message.recipient() : message.author();
        return target.isBlank() ? "" : target;
    }

    /**
     * Builds a context menu for a message.
     *
     * <p>The menu contains plain-body and full-line copy actions, a username copy action for
     * player and admin authors, and a private-reply action when the message has a target. A
     * previously built menu is closed before the new one is returned. The caller opens the
     * returned menu.
     *
     * @param owner   widget that owns the menu and provides the UI context
     * @param message message the actions operate on
     * @param body    plain message body without markup
     * @return newly built context menu
     */
    ContextMenu menu(Widget owner, ChatEntry message, String body) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(message, "message");
        String plainBody = body == null ? "" : body;
        UiContext context = owner.context();
        close();

        MessageMenu menu = new MessageMenu();
        menu.addAction(ChatLocale.tr("action.copyText"), "copy.svg", () -> copy(context, plainBody));
        if (isPlayerMessage(message) && !message.author().isBlank()) {
            menu.addAction(ChatLocale.tr("action.copyAuthor"), "user.svg",
                    () -> copy(context, message.author()));
        }
        menu.addAction(ChatLocale.tr("action.copyLine"), "clipboard.svg",
                () -> copy(context, fullLine(message, plainBody)));
        String target = replyTarget(message);
        if (!target.isEmpty()) {
            ContextMenu.Item item = menu.addAction(ChatLocale.tr("action.reply"), "undo.svg",
                    () -> replyTo(message));
            item.setEnabled(canReplyTo(message));
        }

        this.owner = owner;
        currentMenu = menu;
        menu.setCloseListener(() -> clear(menu));
        return menu;
    }

    /**
     * Reports whether a private reply can currently be started for a message.
     *
     * @param message message to inspect
     * @return true when the message has a target, a reply consumer is configured and replies are enabled
     */
    boolean canReplyTo(ChatEntry message) {
        return message != null && !replyTarget(message).isEmpty()
                && reply != null && canReply.getAsBoolean();
    }

    /**
     * Starts a private reply to a message when it has a target and replies are available.
     *
     * @param message message to reply to
     * @return true when the reply consumer was invoked exactly once
     */
    boolean replyTo(ChatEntry message) {
        if (!canReplyTo(message)) {
            return false;
        }
        reply.accept(replyTarget(message));
        return true;
    }

    /**
     * Reports whether web links can be opened for this log.
     *
     * @return true when a link consumer is configured
     */
    boolean canOpenLinks() {
        return openLink != null;
    }

    /**
     * Opens a validated web link through the configured consumer.
     *
     * <p>The guard accepts only absolute HTTP or HTTPS targets with a host and without user info.
     * The message parser already validates links; this check is the final safety net.
     *
     * @param target absolute web link to open
     * @return true when the consumer was invoked exactly once
     */
    boolean openLink(URI target) {
        if (openLink == null || !isWebLink(target)) {
            return false;
        }
        openLink.accept(target);
        return true;
    }

    /**
     * Reports whether the tracked context menu is currently open.
     *
     * @return true while the tracked menu is open
     */
    boolean isOpen() {
        return currentMenu != null && currentMenu.isOpen();
    }

    /**
     * Closes the tracked menu and forgets its owner.
     */
    void close() {
        ContextMenu menu = currentMenu;
        currentMenu = null;
        owner = null;
        if (menu != null) {
            menu.close();
        }
    }

    /**
     * Closes the tracked menu when it belongs to the given owner.
     *
     * @param owner widget whose menu should be closed
     */
    void closeFor(Widget owner) {
        if (this.owner == owner) {
            close();
        }
    }

    /**
     * Returns the full plain-text representation of a message.
     *
     * <p>The line always includes the original header metadata, even when the row is drawn as a
     * grouped continuation. It combines the time, level label, optional recipient, prefix, author,
     * suffix and the supplied plain body without markup or empty separators.
     *
     * @param message source message
     * @param body    plain message body without markup
     * @return plain text suitable for the clipboard
     */
    static String fullLine(ChatEntry message, String body) {
        Objects.requireNonNull(message, "message");
        StringBuilder line = new StringBuilder();
        appendPart(line, message.time());

        StringBuilder level = new StringBuilder(message.level().label());
        if (!message.recipient().isBlank()) {
            if (!level.isEmpty()) {
                level.append(" • ");
            }
            level.append(message.recipient());
        }
        if (!level.isEmpty()) {
            appendPart(line, "(" + level + ")");
        }

        StringBuilder author = new StringBuilder();
        appendPart(author, message.prefix());
        appendPart(author, message.author());
        appendPart(author, message.suffix());
        String plainBody = body == null ? "" : body;
        if (!author.isEmpty()) {
            appendPart(line, author.toString());
            if (!plainBody.isEmpty()) {
                line.append(": ");
            }
        } else if (!plainBody.isEmpty() && !line.isEmpty()) {
            line.append(' ');
        }
        line.append(plainBody);
        return line.toString();
    }

    private static boolean isPlayerMessage(ChatEntry message) {
        return message.role() == ChatEntry.Role.PLAYER || message.role() == ChatEntry.Role.ADMIN;
    }

    private static boolean isWebLink(URI target) {
        if (target == null || !target.isAbsolute() || target.getUserInfo() != null) {
            return false;
        }
        String scheme = target.getScheme();
        boolean web = "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
        String host = target.getHost();
        return web && host != null && !host.isBlank();
    }

    private static void copy(UiContext context, String text) {
        if (context != null) {
            context.setClipboardText(text);
        }
    }

    private static void appendPart(StringBuilder line, String part) {
        if (part == null || part.isBlank()) {
            return;
        }
        if (!line.isEmpty()) {
            line.append(' ');
        }
        line.append(part);
    }

    /**
     * Context menu that keeps LixUI icons beside its actions.
     */
    private static final class MessageMenu extends ContextMenu {
        private final List<String> iconNames = new ArrayList<>();
        private IconSet icons;

        /**
         * Appends a text action and remembers the bundled icon shown beside it.
         *
         * @param label    item label
         * @param iconName bundled LixUI icon resource name
         * @param action   action run when the item is activated
         * @return the added menu item
         */
        private Item addAction(String label, String iconName, Runnable action) {
            iconNames.add(iconName);
            return addItem(label, action);
        }

        /**
         * Loads the bundled icons and assigns them to the root items before the menu is laid out.
         */
        @Override
        protected void onLayout() {
            applyIcons();
            super.onLayout();
        }

        /**
         * Releases the cached icons together with the menu.
         */
        @Override
        protected void onDetached() {
            if (icons != null) {
                icons.release(context());
            }
            super.onDetached();
        }

        /**
         * Loads or reloads the icons for the current density and attaches them to the root items.
         * Does nothing while the menu has no UI context, so no graphics are loaded without one.
         */
        private void applyIcons() {
            UiContext context = context();
            if (context == null) {
                return;
            }
            if (icons == null) {
                icons = new IconSet(iconNames.toArray(String[]::new));
            }
            int size = Math.max(1, Math.round(iconSize() * context.density()));
            if (icons.matches(context, size)) {
                return;
            }
            icons.reload(context, size);
            List<Item> rows = items();
            for (int index = 0; index < rows.size(); index++) {
                rows.get(index).setIcon(icons.get(index));
            }
        }
    }

    private void clear(ContextMenu menu) {
        if (currentMenu == menu) {
            currentMenu = null;
            owner = null;
        }
    }
}
