package com.p2picks.app;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The Privacy page's text (client/src/features/legal/privacy.tsx, whitespace collapsed), and other repository files,
 * for the tests that hold each of its promises to the code that keeps it. Changing a retention period, a log setting
 * or a provider means changing the page in the same commit, or these tests fail.
 */
public final class PrivacyPage {
    private PrivacyPage() {}

    public static String text() {
        return read("client/src/features/legal/privacy.tsx").replaceAll("\\s+", " ");
    }

    /** The repository root: the first directory with client/ above the test's working directory. */
    public static String root() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null && !Files.isDirectory(dir.resolve("client"))) dir = dir.getParent();
        if (dir == null) throw new IllegalStateException("No repository root (with client/) above the test directory");
        return dir.toString();
    }

    /** A file by its path from the repository root. */
    public static String read(String path) {
        try {
            return Files.readString(Path.of(root(), path));
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
