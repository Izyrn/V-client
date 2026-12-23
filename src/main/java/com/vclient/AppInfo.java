package com.vclient;

import java.nio.file.Path;

/** Where VYRAN keeps its files. */
final class AppInfo {
    private AppInfo() {}

    static Path dataDir() {
        return Vyran.HOME;
    }
}
