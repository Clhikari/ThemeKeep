package dev.themekeep.bridge;

import android.os.Process;

/** Resolves the Theme Manager content directory for the current Android user. */
public final class BridgeManifest {
    private static final String RELATIVE_CONTENT_ROOT = "/Android/data/com.android.thememanager/files/MIUI/theme/.data/content/";

    private BridgeManifest() {
    }

    /** Returns the primary or secondary user content root matching the running process UID. */
    public static String contentRoot() {
        return contentRoot(Process.myUid() / 100000);
    }

    /** Returns the content root directory for an explicit Android user ID. */
    public static String contentRoot(int userId) {
        int safeUserId = Math.max(0, userId);
        return "/storage/emulated/" + safeUserId + RELATIVE_CONTENT_ROOT;
    }
}
