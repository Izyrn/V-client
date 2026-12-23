package com.vclient;

/** VYRAN colours: near-black with one warm yellow accent. */
final class Theme {
    static final String ACCENT = "#FFC72C";
    static final String BACKGROUND = "#0A0A0A";
    static final String SURFACE = "#141414";
    static final String TEXT = "#F2F2F2";
    static final String MUTED = "#9A9A9A";

    private Theme() {}

    static String accentRgba(double alpha) {
        return "rgba(255,199,44," + alpha + ")";
    }
}
