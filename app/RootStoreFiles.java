package dev.themekeep.app;

import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import dev.themekeep.guard.GuardPolicy;
import dev.themekeep.shared.RegistryProtocol;
import dev.themekeep.shared.StoreControlMode;
import dev.themekeep.shared.StrictJson;
import dev.themekeep.shared.ThemeSystemIdentity;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import org.json.JSONObject;

/** Root-only app_process entry point. All writable names derive from a verified package UID. */
public final class RootStoreFiles {
    private static final String ROOT = ThemeSystemIdentity.CONFIG_DIR;
    private static final String STAGING = ROOT + "/.setup";
    private static final String CONFIG = ThemeSystemIdentity.CONFIG_PATH;
    private static final String DIAGNOSTICS = ThemeSystemIdentity.DIAGNOSTICS_DIR;
    private static final String LEGACY = ThemeSystemIdentity.LEGACY_CONFIG_DIR;
    private static final String LABEL = "security.selinux";
    private static final int SAFE_OPEN = OsConstants.O_CLOEXEC | OsConstants.O_NOFOLLOW | OsConstants.O_NONBLOCK;

    private RootStoreFiles() {}

    public static void main(String[] args) {
        try {
            requireRoot();
            if (args.length != 2) throw new IOException("invalid store arguments");
            int uid = Integer.parseInt(args[0]);
            if ("read-status-files".equals(args[1]) && uid >= 0) {
                printStatus(uid);
                return;
            }
            System.out.println(apply(uid, null, args[1]) ? "INIT_OK" : "INIT_SKIPPED");
        } catch (Exception ex) {
            System.err.println("ThemeKeep: " + ex.getMessage());
            System.exit(1);
        }
    }

    private static void requireRoot() throws IOException {
        if (Os.getuid() != 0 || Os.geteuid() != 0) throw new IOException("root required");
    }

    public static boolean apply(int uid, RegistryProtocol.Environment env, String action) throws Exception {
        requireRoot();
        if (uid <= 0 || !("enabled".equals(action) || "disabled".equals(action)
                || "migrate".equals(action) || "upgrade".equals(action))) throw new IOException("invalid store action");
        byte[] systemLabel = label("/data/system");
        StructStat previousRoot = statIfPresent(ROOT);
        if (previousRoot != null && (previousRoot.st_mode & 0022) != 0)
            throw new IOException("store parent writable by other users: " + ROOT);
        setupDirectory(ROOT, 0, 1000, 0755, systemLabel);
        boolean noThemeDirectory = statIfPresent("/data/system/theme") == null;
        byte[] themeLabel;
        if ("disabled".equals(action) && noThemeDirectory && statIfPresent(CONFIG) != null) {
            StructStat configStat = Os.lstat(CONFIG);
            checkRegular(configStat, 0, false, CONFIG);
            themeLabel = Os.getxattr(CONFIG, LABEL);
        } else {
            themeLabel = label("/data/system/theme");
        }
        // This stable inode coordinates all profiles, including bridge publication.
        try (LockedFile lock = lock(StoreControlMode.LOCK_PATH, 0, 1000, 0644, themeLabel)) {
            String existing = text(read(CONFIG, 0, GuardPolicy.MAX_CONFIG_BYTES));
            boolean hadControl = existing != null;
            boolean migrate = "migrate".equals(action);
            boolean upgrade = "upgrade".equals(action);
            boolean owner = ThemeSystemIdentity.REGISTRY_DIR.equals(ThemeSystemIdentity.registryDirForUid(uid));
            if (migrate && (existing != null || !owner)) return false;
            if (existing != null) {
                GuardPolicy.Control previous = GuardPolicy.parseControl(existing);
                if (upgrade && (!previous.enabled || (Os.lstat(CONFIG).st_mode & 07777) != StoreControlMode.DISABLED)) return false;
            } else {
                if (upgrade) return false;
                if (owner && trustedDirectory(LEGACY, 0)) {
                    existing = text(read(ThemeSystemIdentity.LEGACY_CONFIG_PATH, 0, GuardPolicy.MAX_CONFIG_BYTES));
                    if (existing != null) GuardPolicy.parseControl(existing);
                }
                if (migrate && existing == null) return false;
            }
            Boolean enabled = (upgrade || migrate) ? null : Boolean.valueOf("enabled".equals(action));
            if (env == null) {
                if (hadControl && ("disabled".equals(action) || upgrade)) {
                    JSONObject saved = new JSONObject(existing);
                    env = new RegistryProtocol.Environment((String) saved.get("device"), ((Number) saved.get("sdk")).intValue(),
                            (String) saved.get("incremental"), (String) saved.get("framework_sha256"));
                } else {
                    env = new RegistryProtocol.Environment(Build.DEVICE, Build.VERSION.SDK_INT, Build.VERSION.INCREMENTAL,
                            ThemeSystemIdentity.frameworkSha256(GuardPolicy.MAX_FILE_BYTES));
                }
            }
            String json = GuardStoreManager.buildAllowlistJson(existing, enabled, env.frameworkSha256,
                    env.device, env.sdk, env.incremental);
            byte[] configBytes = json.getBytes(StandardCharsets.UTF_8);
            if (configBytes.length > GuardPolicy.MAX_CONFIG_BYTES) throw new IOException("allowlist exceeds size limit");
            boolean active = GuardPolicy.parseControl(json).enabled;
            setupDirectory(STAGING, 0, 0, 0700, systemLabel);
            // Honor OFF before optional repairs; a broken profile store must not leave the bridge active.
            boolean disableFirst = !active && hadControl && "disabled".equals(action);
            if (disableFirst) publish(CONFIG, configBytes, 0, 1000, StoreControlMode.DISABLED, themeLabel);
            if (disableFirst && noThemeDirectory) throw new IOException("已关闭总开关；主题目录尚未就绪，未修复目录");
            try {
                prepareStores(uid, env, systemLabel, themeLabel, owner);
            } catch (Exception ex) {
                if (disableFirst) throw new IOException("已关闭总开关；目录修复失败：" + ex.getMessage(), ex);
                throw ex;
            }
            if (!disableFirst) publish(CONFIG, configBytes, 0, 1000,
                    active ? StoreControlMode.ENABLED : StoreControlMode.DISABLED, themeLabel);
            return true;
        }
    }

    private static void prepareStores(int uid, RegistryProtocol.Environment env, byte[] systemLabel, byte[] themeLabel,
            boolean owner) throws Exception {
        setupDirectory(DIAGNOSTICS, 1000, 1000, 0700, systemLabel);
        for (String name : new String[]{"events.jsonl", "events.1.jsonl", "events.2.jsonl"}) {
            repairJournal(DIAGNOSTICS + "/" + name, systemLabel);
        }
        String registryDir = ThemeSystemIdentity.registryDirForUid(uid);
        separateLegacyProfile(uid, themeLabel, env);
        setupDirectory(registryDir, uid, uid, 0755, themeLabel);
        String registry = ThemeSystemIdentity.registryPathForUid(uid);
        // Older bridge versions only know the publication lock.
        try (LockedFile publisher = lock(registryDir + "/.publish.lock", uid, uid, 0600, themeLabel)) {
            if (owner) migrateRegistry(uid, env, registry, themeLabel);
            repairRegistry(registry, uid, env, themeLabel);
        }
    }

    private static void separateLegacyProfile(int uid, byte[] label, RegistryProtocol.Environment env) throws Exception {
        String old = ThemeSystemIdentity.REGISTRY_DIR;
        StructStat dir = statIfPresent(old);
        if (dir == null || dir.st_uid < 100000 || dir.st_uid % 100000 != uid % 100000) return;
        if (!trustedDirectory(old, dir.st_uid)) return;
        String dest = ThemeSystemIdentity.registryDirForUid(dir.st_uid);
        // Never merge two users' files. Preserve the old directory in a private backup if
        // the profile already has a separate store.
        try (LockedFile publication = lock(old + "/.publish.lock", dir.st_uid, dir.st_uid, 0600, label)) {
            boolean preserveSeparately = statIfPresent(dest) != null;
            if (!preserveSeparately) {
                try {
                    byte[] bytes = read(old + "/registry.json", dir.st_uid, RegistryProtocol.MAX_REGISTRY_BYTES);
                    if (bytes != null) validateRegistry(bytes, env, dir.st_uid);
                } catch (Exception inconsistentOldStore) {
                    // An earlier repair could have changed the owner without updating writer_uid.
                    preserveSeparately = true;
                }
            }
            if (preserveSeparately) dest = STAGING + "/old-registrations-" + dir.st_uid + "-" + UUID.randomUUID();
            Os.rename(old, dest);
            syncDirectory(ROOT);
            if (dest.startsWith(STAGING + "/")) syncDirectory(STAGING);
        }
    }

    private static void validateRegistry(byte[] bytes, RegistryProtocol.Environment env, int uid) throws Exception {
        try {
            RegistryProtocol.parse(text(bytes), env, uid);
        } catch (RegistryProtocol.EnvironmentMismatchException validOlderEnvironment) {
            // Keep the original environment and let the publisher reconcile after an OS update.
        }
    }

    private static void migrateRegistry(int uid, RegistryProtocol.Environment env, String target, byte[] label) throws Exception {
        StructStat targetStat = statIfPresent(target);
        byte[] current = null;
        if (targetStat != null) {
            checkRegular(targetStat, uid, true, target);
            current = read(target, targetStat.st_uid, RegistryProtocol.MAX_REGISTRY_BYTES);
            if (targetStat.st_uid == uid) {
                try {
                    validateRegistry(current, env, uid);
                    return;
                } catch (Exception invalid) {
                    // A legacy cp may have stopped after setting the final name.
                }
            }
        }
        if (!trustedDirectory(LEGACY, 0) || !trustedDirectory(LEGACY + "/registrations", uid)) return;
        byte[] previous = read(ThemeSystemIdentity.LEGACY_REGISTRY_PATH, uid, RegistryProtocol.MAX_REGISTRY_BYTES);
        if (previous == null) return;
        // Earlier releases copied directly into the final name. Recover a strict prefix of
        // the verified source, while preserving independent registry contents.
        if (current != null && (current.length > previous.length || !isPrefix(current, previous))) return;
        validateRegistry(previous, env, uid);
        publish(target, previous, uid, uid, 0644, label);
    }

    private static void repairRegistry(String path, int uid, RegistryProtocol.Environment env, byte[] label) throws Exception {
        StructStat st = statIfPresent(path);
        if (st == null) return;
        checkRegular(st, uid, false, path);
        byte[] raw = read(path, uid, RegistryProtocol.MAX_REGISTRY_BYTES);
        validateRegistry(raw, env, uid);
        FileDescriptor fd = Os.open(path, SAFE_OPEN | OsConstants.O_RDONLY, 0);
        boolean repair;
        try (ParcelFileDescriptor pinned = ParcelFileDescriptor.dup(fd)) {
            if (!ThemeSystemIdentity.sameStat(st, Os.fstat(fd))) throw new IOException("registry changed: " + path);
            repair = st.st_gid != uid || (st.st_mode & 07777) != 0644
                    || !Arrays.equals(Os.getxattr("/proc/self/fd/" + pinned.getFd(), LABEL), label);
        } finally {
            Os.close(fd);
        }
        // Replace only this directory entry; never relabel or chmod an app-owned inode as root.
        if (repair) publish(path, raw, uid, uid, 0644, label);
    }

    private static boolean isPrefix(byte[] prefix, byte[] bytes) {
        for (int i = 0; i < prefix.length; i++) if (prefix[i] != bytes[i]) return false;
        return true;
    }

    private static void printStatus(int uid) {
        System.out.println("===ALLOWLIST===");
        printDocument(ROOT, 0, CONFIG, 0, GuardPolicy.MAX_CONFIG_BYTES);
        System.out.println("===LEGACY_ALLOWLIST===");
        if (uid > 0 && ThemeSystemIdentity.REGISTRY_DIR.equals(ThemeSystemIdentity.registryDirForUid(uid)))
            printDocument(LEGACY, 0, ThemeSystemIdentity.LEGACY_CONFIG_PATH, 0, GuardPolicy.MAX_CONFIG_BYTES);
        System.out.println("===REGISTRY===");
        if (uid > 0) {
            try {
                if (trustedDirectory(ROOT, 0)) printDocument(ThemeSystemIdentity.registryDirForUid(uid), uid,
                        ThemeSystemIdentity.registryPathForUid(uid), uid, RegistryProtocol.MAX_REGISTRY_BYTES);
            } catch (Exception ignored) {
                System.out.println("{invalid");
            }
        }
    }

    private static void printDocument(String dir, int dirUid, String path, int uid, int limit) {
        try {
            if (!trustedDirectory(dir, dirUid)) return;
            String raw = text(read(path, uid, limit));
            if (raw != null) {
                StrictJson.validate(raw);
                System.out.println(raw);
            }
        } catch (Exception invalidOrUnreadable) {
            System.out.println("{invalid");
        }
    }

    private static String text(byte[] data) throws Exception {
        return data == null ? null : StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
    }

    private static boolean trustedDirectory(String path, int uid) throws Exception {
        StructStat st = statIfPresent(path);
        if (st == null) return false;
        if (!OsConstants.S_ISDIR(st.st_mode) || st.st_uid != uid || (st.st_mode & 0022) != 0)
            throw new IOException("untrusted directory: " + path);
        return true;
    }

    private static StructStat statIfPresent(String path) throws Exception {
        try {
            return Os.lstat(path);
        } catch (ErrnoException ex) {
            if (ex.errno == OsConstants.ENOENT) return null;
            throw ex;
        }
    }

    private static byte[] read(String path, int uid, int limit) throws Exception {
        StructStat st = statIfPresent(path);
        if (st == null) return null;
        checkRegular(st, uid, false, path);
        if ((st.st_mode & 0022) != 0) throw new IOException("file writable by other users: " + path);
        if (st.st_size < 0 || st.st_size > limit) throw new IOException("file exceeds size limit: " + path);
        FileDescriptor fd = Os.open(path, SAFE_OPEN | OsConstants.O_RDONLY, 0);
        try {
            if (!ThemeSystemIdentity.sameStat(st, Os.fstat(fd))) throw new IOException("file changed: " + path);
            byte[] result = new byte[(int) st.st_size];
            for (int offset = 0; offset < result.length;) {
                int n = Os.pread(fd, result, offset, result.length - offset, offset);
                if (n <= 0) throw new IOException("incomplete read: " + path);
                offset += n;
            }
            if (!ThemeSystemIdentity.sameStat(st, Os.fstat(fd)) || !ThemeSystemIdentity.sameStat(st, Os.lstat(path)))
                throw new IOException("file changed: " + path);
            return result;
        } finally {
            Os.close(fd);
        }
    }

    private static byte[] label(String path) throws Exception {
        if (!OsConstants.S_ISDIR(Os.lstat(path).st_mode)) throw new IOException("invalid label reference: " + path);
        byte[] value = Os.getxattr(path, LABEL);
        if (!new String(value, StandardCharsets.US_ASCII).startsWith("u:object_r:"))
            throw new IOException("missing SELinux label: " + path);
        return value;
    }

    private static void setupDirectory(String path, int uid, int gid, int mode, byte[] label) throws Exception {
        try {
            Os.mkdir(path, 0700);
        } catch (ErrnoException ex) {
            if (ex.errno != OsConstants.EEXIST) throw ex;
        }
        FileDescriptor fd = Os.open(path, SAFE_OPEN | OsConstants.O_RDONLY, 0);
        try {
            StructStat st = Os.fstat(fd);
            if (!OsConstants.S_ISDIR(st.st_mode) || (st.st_uid != uid && st.st_uid != 0))
                throw new IOException("untrusted directory: " + path);
            attributes(fd, uid, gid, mode, label);
        } finally {
            Os.close(fd);
        }
    }

    private static void checkRegular(StructStat st, int uid, boolean allowRoot, String path) throws IOException {
        if (!ThemeSystemIdentity.isRegularFile(st) || (st.st_uid != uid && !(allowRoot && st.st_uid == 0)))
            throw new IOException("unexpected file owner or type: " + path);
    }

    private static void repairJournal(String path, byte[] label) throws Exception {
        StructStat expected = statIfPresent(path);
        if (expected == null) return;
        checkRegular(expected, 1000, true, path);
        FileDescriptor fd = Os.open(path, SAFE_OPEN | OsConstants.O_RDONLY, 0);
        try {
            StructStat actual = Os.fstat(fd);
            checkRegular(actual, 1000, true, path);
            if (actual.st_dev != expected.st_dev || actual.st_ino != expected.st_ino) throw new IOException("file changed: " + path);
            attributes(fd, 1000, 1000, 0600, label);
        } finally {
            Os.close(fd);
        }
    }

    private static void attributes(FileDescriptor fd, int uid, int gid, int mode, byte[] label) throws Exception {
        StructStat before = Os.fstat(fd);
        if (before.st_uid != uid || before.st_gid != gid) Os.fchown(fd, uid, gid);
        if ((before.st_mode & 07777) != mode) Os.fchmod(fd, mode);
        // Android exposes path-based setxattr. A duplicate held in this process pins the
        // same inode across ownership, mode and SELinux repairs even if the name rotates.
        try (ParcelFileDescriptor pinned = ParcelFileDescriptor.dup(fd)) {
            String stable = "/proc/self/fd/" + pinned.getFd();
            if (!Arrays.equals(Os.getxattr(stable, LABEL), label)) Os.setxattr(stable, LABEL, label, 0);
        }
    }

    private static void publish(String dest, byte[] data, int uid, int gid, int mode, byte[] label) throws Exception {
        // The staging name always lives beneath the root-owned parent, even for profile registries.
        String tmp = STAGING + "/file-" + UUID.randomUUID();
        FileDescriptor fd = Os.open(tmp, SAFE_OPEN | OsConstants.O_CREAT | OsConstants.O_EXCL | OsConstants.O_WRONLY, 0600);
        boolean renamed = false;
        try {
            try {
                for (int offset = 0; offset < data.length;) {
                    int n = Os.write(fd, data, offset, data.length - offset);
                    if (n <= 0) throw new IOException("incomplete write: " + dest);
                    offset += n;
                }
                attributes(fd, uid, gid, mode, label);
                Os.fsync(fd);
            } finally {
                Os.close(fd);
            }
            Os.rename(tmp, dest);
            renamed = true;
            syncDirectory(dest.substring(0, dest.lastIndexOf('/')));
            syncDirectory(STAGING);
        } finally {
            if (!renamed) Os.remove(tmp);
        }
    }

    private static void syncDirectory(String path) throws Exception {
        FileDescriptor fd = Os.open(path, SAFE_OPEN | OsConstants.O_RDONLY, 0);
        try {
            if (!OsConstants.S_ISDIR(Os.fstat(fd).st_mode)) throw new IOException("invalid directory: " + path);
            Os.fsync(fd);
        } finally {
            Os.close(fd);
        }
    }

    private static LockedFile lock(String path, int uid, int gid, int mode, byte[] label) throws Exception {
        LockedFile result = openLock(path, uid, gid, mode, label, true);
        return result == null ? openLock(path, uid, gid, mode, label, false) : result;
    }

    private static LockedFile openLock(String path, int uid, int gid, int mode, byte[] label, boolean allowRepair) throws Exception {
        FileDescriptor fd;
        boolean created = false;
        try {
            fd = Os.open(path, SAFE_OPEN | OsConstants.O_RDWR | OsConstants.O_CREAT | OsConstants.O_EXCL, 0600);
            created = true;
        } catch (ErrnoException ex) {
            if (ex.errno != OsConstants.EEXIST) throw ex;
            fd = Os.open(path, SAFE_OPEN | OsConstants.O_RDWR, 0);
        }
        try {
            StructStat st = Os.fstat(fd);
            checkRegular(st, uid, created || uid != 0, path);
            if (st.st_size != 0) throw new IOException("invalid lock: " + path);
            if (!created && uid != 0) {
                boolean needsReplacement;
                try (ParcelFileDescriptor pinned = ParcelFileDescriptor.dup(fd)) {
                    needsReplacement = st.st_uid != uid || st.st_gid != gid || (st.st_mode & 0600) != 0600
                            || (st.st_mode & 0022) != 0
                            || !Arrays.equals(Os.getxattr("/proc/self/fd/" + pinned.getFd(), LABEL), label);
                }
                if (needsReplacement) {
                    if (!allowRepair) throw new IOException("publication lock did not stabilize");
                    // Existing entries beneath the app's directory are never chowned or
                    // relabelled in-place. This also recovers a root-owned interrupted creation.
                    try (FileOutputStream stream = new FileOutputStream(fd); FileLock old = stream.getChannel().tryLock()) {
                        if (old == null) throw new IOException("存储正在使用，请重试");
                        StructStat current = Os.lstat(path);
                        if (current.st_dev != st.st_dev || current.st_ino != st.st_ino)
                            throw new IOException("publication lock changed");
                        publish(path, new byte[0], uid, gid, mode, label);
                    }
                    Os.close(fd);
                    return null;
                }
            } else {
                attributes(fd, uid, gid, mode, label);
            }
            // Acquiring after attributes() matters on POSIX: closing a duplicate fd can
            // release advisory locks on this inode held by the process.
            LockedFile held = new LockedFile(fd);
            StructStat now = Os.lstat(path);
            if (now.st_dev != st.st_dev || now.st_ino != st.st_ino) {
                held.releaseChannel();
                throw new IOException("lock replaced: " + path);
            }
            return held;
        } catch (Exception ex) {
            Os.close(fd);
            throw ex;
        }
    }

    private static final class LockedFile implements AutoCloseable {
        final FileDescriptor fd;
        final FileOutputStream stream;
        final FileLock lock;

        LockedFile(FileDescriptor fd) throws IOException {
            this.fd = fd;
            stream = new FileOutputStream(fd);
            lock = stream.getChannel().tryLock();
            if (lock == null) {
                stream.close();
                throw new IOException("存储正在使用，请重试");
            }
        }

        void releaseChannel() throws IOException {
            try {
                lock.release();
            } finally {
                stream.close();
            }
        }

        @Override public void close() throws Exception {
            try {
                releaseChannel();
            } finally {
                Os.close(fd);
            }
        }
    }
}
