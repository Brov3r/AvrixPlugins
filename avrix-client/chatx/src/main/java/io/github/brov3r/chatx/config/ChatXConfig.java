package io.github.brov3r.chatx.config;

import org.spongepowered.configurate.objectmapping.ConfigSerializable;

/**
 * Persistent ChatX settings stored in {@code plugins/chatx/config.yml}.
 */
@ConfigSerializable
public final class ChatXConfig {
    public boolean showTime = true;
    public boolean showIcons = true;
    public boolean showLevel = true;
    public boolean showServerAuthor = false;
    public boolean showPrefixes = false;
    public boolean showSuffixes = false;
    public boolean showRadio = true;
    public boolean showTitleBar = true;
    public boolean groupMessages = false;
    public boolean mentionSound = true;
    public String fontSize = "MEDIUM";
    public int opacity = 100;
    public int shadowOpacity = 85;
    public int historyOpacity = 100;
    public int historyLimit = 500;
    public int fadeSeconds = 10;
    public int messageSpacing = 3;
    public int windowX = 0;
    public int windowY = 0;
    public int windowWidth = 0;
    public int windowHeight = 0;
    public Colors colors = new Colors();

    /**
     * Persistent chat color palette.
     */
    @ConfigSerializable
    public static final class Colors {
        public String player = "#7EA6F5";
        public String admin = "#E7B75F";
        public String server = "#86C46A";
        public String time = "#9AA3AD";
        public String prefix = "#C39BF2";
        public String suffix = "#E39A5B";
        public String text = "#F2F2F2";
        public String levelAll = "#86C46A";
        public String levelSay = "#7EA6F5";
        public String levelAdmin = "#E7B75F";
        public String levelSafehouse = "#C39BF2";
        public String levelFaction = "#E39A5B";
        public String levelWhisper = "#9AA3AD";
        public String levelYell = "#F29B76";
    }
}
