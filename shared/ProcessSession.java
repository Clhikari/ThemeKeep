package dev.themekeep.shared;

import android.os.Process;
import android.os.SystemClock;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/** Identifies lifecycle messages from the process currently observed by the management UI. */
public final class ProcessSession {
    private ProcessSession() {}

    public static String bootId() {
        try {
            String id = readLine("/proc/sys/kernel/random/boot_id");
            if (id != null && id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) {
                return id;
            }
        } catch (IOException | SecurityException ignored) {
        }
        return "unknown";
    }

    public static String logSuffix() {
        try {
            String stat = readLine("/proc/self/stat");
            // The command in parentheses may itself contain spaces and closing parentheses.
            int end = stat == null ? -1 : stat.lastIndexOf(") ");
            if (end < 0) return "";
            String[] fields = stat.substring(end + 2).split(" +");
            if (fields.length < 20 || !fields[19].matches("[0-9]+")) return "";
            String boot = bootId();
            if ("unknown".equals(boot)) {
                // App SELinux domains may deny boot_id. An adjusted wall clock can make
                // this fallback unverifiable, in which case the UI reports no ready signal.
                boot = "wall-" + bootWallSeconds();
            }
            return " session=" + Process.myPid() + ":" + fields[19] + ":" + boot;
        } catch (IOException | SecurityException ignored) {
            return "";
        }
    }

    public static long bootWallSeconds() {
        return (System.currentTimeMillis() - SystemClock.elapsedRealtime()) / 1000L;
    }

    private static String readLine(String path) throws IOException {
        try (BufferedReader reader = Files.newBufferedReader(Paths.get(path), StandardCharsets.US_ASCII)) {
            return reader.readLine();
        }
    }
}
