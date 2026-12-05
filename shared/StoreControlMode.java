package dev.themekeep.shared;

/**
 * The manager publishes the mode and JSON enabled flag together by replacing the allowlist.
 * The bridge can inspect the mode without reading the private entries. Legacy mode 0640 grants no approval.
 */
public final class StoreControlMode {
    /** The manager locks this persistent file exclusively. Bridge commits take a shared lock. */
    public static final String LOCK_PATH = ThemeSystemIdentity.CONFIG_DIR + "/.control.lock";
    public static final int ENABLED = 0440;
    public static final int DISABLED = 0640;

    private StoreControlMode() {
    }
}
