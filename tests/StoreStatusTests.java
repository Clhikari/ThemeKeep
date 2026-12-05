package dev.themekeep.app;

public final class StoreStatusTests {
    private static final String SYSTEM = "u:object_r:system_data_file:s0";
    private static final String THEME = "u:object_r:theme_data_file:s0:c12,c23";
    private static final String LOCK = "0:1000:81a4:1:0:" + THEME;
    private static final String VALID = String.join("\n",
            "0:1000:41ed:4:4096:" + SYSTEM,
            "1000:1000:41c0:2:4096:" + SYSTEM,
            "1010311:1010311:41ed:2:4096:" + THEME,
            "0:1000:8120:1:200:" + THEME,
            "1000:1000:41fd:20:4096:" + SYSTEM,
            "1000:1000:41ed:8:4096:" + THEME, LOCK);

    public static int run() {
        GuardStoreManager.Status status = new GuardStoreManager.Status();
        status.themeManagerTrusted = true;
        status.themeManagerUid = 1010311;
        status.allowlistValid = true;
        status.allowlistEnabled = true;
        expect(status, VALID, true, false);
        expect(status, VALID.replace("8120:1", "8180:1"), false, false); // 0600
        expect(status, VALID.replace("0:1000:8120", "0:0:8120"), false, false);
        expect(status, VALID.replace("8120:1", "8120:2"), false, false);
        expect(status, VALID.replace("1010311:1010311", "10311:10311"), false, false);
        expect(status, VALID.replace("41c0:2", "81c0:2"), false, false); // regular file in place of directory
        expect(status, VALID.replace("41ed:4", "41b0:4"), false, false); // parent cannot be traversed
        expect(status, VALID.replace("41ed:2:4096:" + THEME, "41ed:2:4096:" + SYSTEM), false, false);
        expect(status, VALID.replace("8120:1:200:" + THEME, "8120:1:200:" + SYSTEM), false, false);
        expect(status, VALID.replace(LOCK, "MISSING"), false, false);
        expect(status, VALID.replace(LOCK, "0:1000:81a4:1:8:" + THEME), false, false);
        expect(status, VALID.replace(LOCK, "0:1000:81a4:1:0:" + SYSTEM), false, false);
        expect(status, VALID.replace("41ed:8:4096:" + THEME, "41ed:8:4096:?"), false, false);
        if (!status.storePermissionStatus.contains("无法核实")) {
            throw new AssertionError("unknown SELinux label should have a read-status message");
        }
        String legacyMode = VALID.replace("8120:1", "81a0:1"); // 0640
        expect(status, legacyMode, false, true);
        expect(status, legacyMode.replace(LOCK, "MISSING"), false, true);
        expect(status, legacyMode.replace("0:1000:41ed:4", "1000:1000:41ed:4"), false, false);
        status.allowlistEnabled = false;
        expect(status, legacyMode, true, false);
        expect(status, VALID, false, false);
        status.themeManagerTrusted = false;
        expect(status, legacyMode, false, false);
        GuardStoreManager.Status registryStatus = new GuardStoreManager.Status();
        registryStatus.themeManagerUid = 1010311;
        GuardStoreManager.parseRegistryAndMergeComponents("{\"components\":[]}", registryStatus);
        if (registryStatus.storeError.isEmpty()) {
            throw new AssertionError("Malformed registry must appear as unreadable");
        }
        return 21;
    }

    private static void expect(GuardStoreManager.Status status, String stat, boolean healthy, boolean legacy) {
        GuardStoreManager.parseStatSection(stat, status);
        if (status.dirsValid != healthy || status.legacyEnabledMode != legacy) {
            throw new AssertionError("unexpected store status: " + status.storePermissionStatus + "\n" + stat);
        }
    }
}
