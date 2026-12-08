package io.github.brov3r.richmessages.config;

import org.spongepowered.configurate.objectmapping.ConfigSerializable;

/**
 * One configurable chat message with an optional color.
 *
 * @param text  message template; placeholders use the {@code <NAME>} form
 * @param color optional color name, hex value, or {@code r,g,b} channels
 */
@ConfigSerializable
public record MessageTemplate(String text, String color) {

    /**
     * Creates a normalized message template.
     */
    public MessageTemplate {
        if (text == null) {
            text = "";
        }
        if (color == null) {
            color = "";
        }
    }
}
