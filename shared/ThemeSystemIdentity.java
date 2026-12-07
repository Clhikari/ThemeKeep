package dev.themekeep.shared;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.MessageDigest;

/** Shared runtime checks for framework digests and verified system Theme Manager identity. */
public final class ThemeSystemIdentity {
    public static final String APP_PACKAGE = "io.github.clhikari.themekeep";
    public static final String THEME_MANAGER_PACKAGE = "com.android.thememanager";
    public static final String BRIDGE_LOG_PREFIX = "[ThemeStoreBridge] ";
    public static final String CONFIG_DIR = "/data/system/themekeep";
    public static final String LEGACY_CONFIG_DIR = "/data/system/local_theme_guard";
    public static final String CONFIG_PATH = CONFIG_DIR + "/allowlist.json";
    public static final String LEGACY_CONFIG_PATH = LEGACY_CONFIG_DIR + "/allowlist.json";
    public static final String DIAGNOSTICS_DIR = CONFIG_DIR + "/diagnostics";
    public static final String DIAGNOSTICS_PROBE_DIR = DIAGNOSTICS_DIR + "/probe";
    public static final String EVENTS_PATH = DIAGNOSTICS_DIR + "/events.jsonl";
    public static final String REGISTRY_DIR = CONFIG_DIR + "/registrations";
    public static final String REGISTRY_PATH = REGISTRY_DIR + "/registry.json";
    public static final String LEGACY_REGISTRY_PATH = LEGACY_CONFIG_DIR + "/registrations/registry.json";
    public static final String[] FRAMEWORK_CANDIDATES = {
        "/system_ext/framework/miui-framework.jar",
        "/system/framework/miui-framework.jar"
    };
    private static final String[] STOCK_APK_PREFIXES = {
        "/product/app/",
        "/product/priv-app/",
        "/system_ext/app/",
        "/system_ext/priv-app/",
        "/system/app/",
        "/system/priv-app/"
    };

    private ThemeSystemIdentity() {
    }

    public static String registryDirForUid(int uid) {
        if (uid <= 0) {
            throw new IllegalArgumentException("invalid Theme Manager UID");
        }
        int userId = uid / 100000;
        return userId == 0 ? REGISTRY_DIR : REGISTRY_DIR + "-" + userId;
    }

    public static String registryPathForUid(int uid) {
        return registryDirForUid(uid) + "/registry.json";
    }

    /** Returns true when path points cleanly to an APK inside a read-only system partition. */
    public static boolean isStockApkPath(String path) {
        if (path == null || path.isEmpty() || path.contains("..") || path.contains("//") || !path.endsWith(".apk")) {
            return false;
        }
        for (String prefix : STOCK_APK_PREFIXES) {
            if (path.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /** Returns true when path points cleanly to an updated system APK under /data/app/. */
    public static boolean isUpdatedSystemApkPath(String path) {
        return path != null
                && !path.isEmpty()
                && !path.contains("..")
                && !path.contains("//")
                && path.endsWith(".apk")
                && path.startsWith("/data/app/");
    }

    /** Validates ApplicationInfo metadata for the official system Theme Manager package. */
    public static boolean isSystemThemeAppMetadata(ApplicationInfo info) {
        if (info == null || info.uid <= 0 || !THEME_MANAGER_PACKAGE.equals(info.packageName)) {
            return false;
        }
        if ((info.flags & ApplicationInfo.FLAG_SYSTEM) == 0) {
            return false;
        }
        if (isStockApkPath(info.sourceDir)) {
            return true;
        }
        return (info.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                && isUpdatedSystemApkPath(info.sourceDir);
    }

    /** Verifies both ApplicationInfo metadata and on-disk APK ownership for Theme Manager. */
    public static boolean isTrustedThemeManagerApk(ApplicationInfo info) throws Exception {
        if (!isSystemThemeAppMetadata(info)) {
            return false;
        }
        StructStat st = Os.lstat(info.sourceDir);
        if (!isRegularFile(st) || st.st_size <= 0 || st.st_size > RegistryProtocol.MAX_FILE_BYTES) {
            return false;
        }
        if (isStockApkPath(info.sourceDir)) {
            return st.st_uid == 0;
        }
        return st.st_uid == 0 || st.st_uid == 1000;
    }

    /** Resolves the verified system UID of com.android.thememanager from PackageManager. */
    public static int resolveThemeManagerUid(Context context, boolean verifyApkOnDisk) throws Exception {
        if (context == null) {
            throw new IOException("missing context for theme manager resolution");
        }
        PackageManager pm = context.getPackageManager();
        if (pm == null) {
            throw new IOException("missing package manager");
        }
        ApplicationInfo info = pm.getApplicationInfo(THEME_MANAGER_PACKAGE, 0);
        boolean trusted = verifyApkOnDisk ? isTrustedThemeManagerApk(info) : isSystemThemeAppMetadata(info);
        if (!trusted) {
            throw new IOException("untrusted theme manager package");
        }
        return info.uid;
    }

    /** Attempts to retrieve system_server Context via ActivityThread without throwing. */
    public static Context trySystemContext() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object current = at.getMethod("currentActivityThread").invoke(null);
            if (current != null) {
                Object ctx = at.getMethod("getSystemContext").invoke(current);
                if (ctx instanceof Context) {
                    return (Context) ctx;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** Computes the SHA-256 digest of the runtime MIUI/HyperOS framework jar. */
    public static String frameworkSha256(long maxBytes) throws Exception {
        for (String candidate : FRAMEWORK_CANDIDATES) {
            try {
                StructStat st = Os.lstat(candidate);
                if (!isRegularFile(st) || st.st_size <= 0 || st.st_size > maxBytes) {
                    throw new IOException("framework identity: " + candidate);
                }
                return hashFileBounded(candidate, st, SystemClock.elapsedRealtime() + 20000L, false);
            } catch (ErrnoException e) {
                if (e.errno != OsConstants.ENOENT) {
                    throw e;
                }
            }
        }
        throw new IOException("framework jar missing");
    }

    /** Computes lowercase hex SHA-256 with TOCTOU stat checks and bounded read deadline. */
    public static String hashFileBounded(String path, StructStat expected, long deadlineElapsedMs, boolean requireCanonical) throws Exception {
        if ((requireCanonical && !canonical(path)) || !isRegularFile(expected)) {
            throw new IOException("untrusted file: " + path);
        }
        FileDescriptor fd = Os.open(path, OsConstants.O_RDONLY | OsConstants.O_CLOEXEC | OsConstants.O_NOFOLLOW, 0);
        try {
            FileInputStream in = new FileInputStream(fd);
            try {
                if (!sameStat(expected, Os.fstat(fd))) {
                    throw new IOException("changed before hash: " + path);
                }
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                byte[] buf = new byte[65536];
                long readTotal = 0L;
                while (true) {
                    int n = in.read(buf);
                    if (n == -1) {
                        if (readTotal != expected.st_size
                                || !sameStat(expected, Os.fstat(fd))
                                || !sameStat(expected, Os.lstat(path))
                                || (requireCanonical && !canonical(path))) {
                            throw new IOException("changed during hash: " + path);
                        }
                        String hex = toHex(digest.digest());
                        in.close();
                        Os.close(fd);
                        return hex;
                    }
                    readTotal += n;
                    if (readTotal > expected.st_size || SystemClock.elapsedRealtime() > deadlineElapsedMs || Thread.currentThread().isInterrupted()) {
                        throw new IOException("bounded hash stopped: " + path);
                    }
                    digest.update(buf, 0, n);
                }
            } catch (Throwable th) {
                try {
                    in.close();
                } catch (Throwable suppressed) {
                    th.addSuppressed(suppressed);
                }
                throw th;
            }
        } catch (Throwable th) {
            try {
                Os.close(fd);
            } catch (Throwable suppressed) {
                th.addSuppressed(suppressed);
            }
            throw th;
        }
    }

    public static boolean canonical(String path) throws IOException {
        return path != null && path.equals(new File(path).getCanonicalPath());
    }

    public static boolean isRegularFile(StructStat st) {
        return st != null && OsConstants.S_ISREG(st.st_mode) && st.st_nlink == 1;
    }

    public static boolean sameStat(StructStat a, StructStat b) {
        return a != null && b != null
                && a.st_dev == b.st_dev
                && a.st_ino == b.st_ino
                && a.st_mode == b.st_mode
                && a.st_uid == b.st_uid
                && a.st_gid == b.st_gid
                && a.st_nlink == b.st_nlink
                && a.st_size == b.st_size
                && a.st_mtim.tv_sec == b.st_mtim.tv_sec
                && a.st_mtim.tv_nsec == b.st_mtim.tv_nsec
                && a.st_ctim.tv_sec == b.st_ctim.tv_sec
                && a.st_ctim.tv_nsec == b.st_ctim.tv_nsec;
    }

    public static String toHex(byte[] bytes) {
        char[] hexDigits = "0123456789abcdef".toCharArray();
        char[] chars = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int j = i * 2;
            byte b = bytes[i];
            chars[j] = hexDigits[(b & 255) >>> 4];
            chars[j + 1] = hexDigits[b & 15];
        }
        return new String(chars);
    }
}
