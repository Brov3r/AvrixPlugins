package io.github.brov3r.citizens.api;

/**
 * Gesture and environment activities that citizens can simulate or perform.
 */
public enum CitizenActivity {
    /** Friendly greeting wave. */
    WAVE,
    /** Parting wave. */
    WAVE_BYE,
    /** Short acknowledging nod. */
    NOD,
    /** Applause gesture. */
    CLAP,
    /** Grateful gesture. */
    THANK,
    /** Positive thumbs-up gesture. */
    THUMBS_UP,
    /** Sitting pose or interaction. */
    SIT,
    /** Eating interaction. */
    EAT,
    /** Drinking interaction. */
    DRINK,
    /** Washing interaction. */
    WASH,
    /** Container looting interaction. */
    LOOT,
    /** Opening a door. */
    OPEN_DOOR,
    /** Closing a door. */
    CLOSE_DOOR,
    /** Visual bandaging gesture only; actual healing is triggered separately and this emote changes no HP. */
    BANDAGE,
    /**
     * Visual stop gesture only; it does not cancel the current action or activity.
     * Use {@link CitizensApi#stopActivity} to cancel an ongoing activity.
     */
    STOP_GESTURE,
    /** Visual shout gesture only. */
    SHOUT
}
