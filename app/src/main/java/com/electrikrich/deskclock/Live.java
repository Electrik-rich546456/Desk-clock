package com.electrikrich.deskclock;

/** Values the clock screen measures that the web page also shows. */
public final class Live {
    /** Latest light sensor reading in lux, or -1 if none yet. */
    public static volatile float lux = -1f;
    /** Backlight % the clock is currently showing. */
    public static volatile float backlight = -1f;
    /** Last power saving report, for the web page. */
    public static volatile String powerReport = "";
    /** Last charge limit action, for the web page. */
    public static volatile String chargeNote = "";
    /** Last update check / install message, for the web page. */
    public static volatile String updateNote = "";

    private Live() { }
}
