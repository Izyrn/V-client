package com.vclient;

import javafx.stage.Stage;

import java.util.concurrent.ExecutorService;

/** What the Browser page needs from the VYRAN window. */
interface FeatureHost {
    Stage stage();

    ExecutorService executor();

    void log(String line);

    /** Re-draws the current page after the colour theme changed. */
    void themeChanged();
}
