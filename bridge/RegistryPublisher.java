package dev.themekeep.bridge;

import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import java.io.ByteArrayOutputStream;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileLock;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import dev.themekeep.guard.GuardPolicy;
import dev.themekeep.shared.RegistryProtocol;
import dev.themekeep.shared.StoreControlMode;
import dev.themekeep.shared.ThemeSystemIdentity;

/** Atomically publishes active local theme digests to the shared registration file. */
public final class RegistryPublisher {
    private static final String PARENT = ThemeSystemIdentity.CONFIG_DIR;
    private final String directory;
    private final String registryPath;
    private final String lockPath;
    private final RegistryProtocol.Environment environment;
    private final int writerUid;

    public RegistryPublisher(RegistryProtocol.Environment environment, int writerUid) {
        if (environment == null) {
            throw new IllegalArgumentException("null environment");
        }
        if (writerUid <= 0) {
            throw new IllegalArgumentException("invalid writer uid");
        }
        this.environment = environment;
        this.writerUid = writerUid;
        directory = ThemeSystemIdentity.registryDirForUid(writerUid);
        registryPath = ThemeSystemIdentity.registryPathForUid(writerUid);
        lockPath = directory + "/.publish.lock";
    }

    public int publish(StableFiles.Verified verified) throws Exception {
        return publish(verified, enabledControl());
    }

    int publish(StableFiles.Verified verified, StructStat control) throws Exception {
        trustedParents();
        if (control == null || !StableFiles.same(control, enabledControl())) {
            throw new IOException("master switch disabled or changed");
        }
        FileDescriptor lockFd = Os.open(lockPath, OsConstants.O_RDWR | OsConstants.O_CREAT | OsConstants.O_CLOEXEC | OsConstants.O_NOFOLLOW, 384);
        try {
            FileOutputStream lockStream = new FileOutputStream(lockFd);
            try {
                StructStat lockStat = Os.fstat(lockFd);
                if (!trustedFile(lockStat) || !StableFiles.same(lockStat, Os.lstat(lockPath))) {
                    throw new IOException("untrusted publication lock");
                }
                FileLock fileLock = lockStream.getChannel().tryLock();
                try {
                    if (fileLock == null) {
                        throw new IOException("registry busy");
                    }
                    trustedParents();
                    RegistryProtocol.Document registry = readRegistry();
                    if (!registry.enabled) {
                        throw new IOException("registry disabled");
                    }
                    final long deadlineMs = SystemClock.elapsedRealtime() + 60000L;
                    final HashMap<String, String> digestCache = new HashMap<>();
                    List<RegistryProtocol.Entry> merged = RegistryProtocol.mergeActive(registry.entries, verified.entries, new RegistryProtocol.ActiveMatcher() {
                        @Override
                        public final boolean matches(RegistryProtocol.Entry entry) throws Exception {
                            return RegistryPublisher.matchesActiveTarget(digestCache, deadlineMs, entry);
                        }
                    });
                    if (!verified.stillStable()) {
                        throw new IOException("source changed before publication");
                    }
                    RegistryProtocol.Document updated = new RegistryProtocol.Document(true, UUID.randomUUID().toString(), merged);
                    writeAtomic(RegistryProtocol.serialize(updated, this.environment, this.writerUid).getBytes(StandardCharsets.UTF_8), updated.generation, control);
                    int size = merged.size();
                    if (fileLock != null) {
                        fileLock.close();
                    }
                    lockStream.close();
                    Os.close(lockFd);
                    return size;
                } catch (Throwable th) {
                    if (fileLock != null) {
                        try {
                            fileLock.close();
                        } catch (Throwable suppressed) {
                            th.addSuppressed(suppressed);
                        }
                    }
                    throw th;
                }
            } catch (Throwable th) {
                try {
                    lockStream.close();
                } catch (Throwable suppressed) {
                    th.addSuppressed(suppressed);
                }
                throw th;
            }
        } catch (Throwable th) {
            Os.close(lockFd);
            throw th;
        }
    }

    static boolean matchesActiveTarget(Map<String, String> cache, long deadlineMs, RegistryProtocol.Entry entry) throws Exception {
        String key = entry.path + "\n" + entry.size;
        if (!cache.containsKey(key)) {
            try {
                StructStat st = Os.lstat(entry.path);
                if (!StableFiles.regular(st) || st.st_size != entry.size || !StableFiles.canonical(entry.path)) {
                    cache.put(key, "");
                } else {
                    cache.put(key, StableFiles.hash(entry.path, st, deadlineMs));
                }
            } catch (ErrnoException e) {
                if (e.errno != OsConstants.ENOENT) {
                    throw e;
                }
                cache.put(key, "");
                return false;
            }
        }
        return entry.sha256.equals(cache.get(key));
    }

    private void trustedParents() throws Exception {
        StructStat parentStat = Os.lstat(PARENT);
        StructStat dirStat = Os.lstat(directory);
        if (!OsConstants.S_ISDIR(parentStat.st_mode)
                || parentStat.st_uid != 0
                || (parentStat.st_mode & 18) != 0
                || !StableFiles.canonical(PARENT)
                || !OsConstants.S_ISDIR(dirStat.st_mode)
                || dirStat.st_uid != this.writerUid
                || dirStat.st_gid != this.writerUid
                || (dirStat.st_mode & 18) != 0
                || !StableFiles.canonical(directory)) {
            throw new IOException("untrusted registry directories");
        }
    }

    StructStat enabledControl() throws Exception {
        String path = ThemeSystemIdentity.CONFIG_PATH;
        StructStat config;
        try {
            config = Os.lstat(path);
        } catch (ErrnoException e) {
            if (e.errno == OsConstants.ENOENT) {
                return null;
            }
            throw e;
        }
        if (!StableFiles.regular(config) || config.st_uid != 0 || config.st_gid != 1000
                || (config.st_mode & 07777) != StoreControlMode.ENABLED || config.st_size <= 0
                || config.st_size > GuardPolicy.MAX_CONFIG_BYTES || !StableFiles.canonical(path)) {
            return null;
        }
        return config;
    }

    private void commitWhileEnabled(String temporaryPath, StructStat control) throws Exception {
        String lockPath = StoreControlMode.LOCK_PATH;
        FileDescriptor fd = Os.open(lockPath, OsConstants.O_RDONLY | OsConstants.O_NOFOLLOW | OsConstants.O_CLOEXEC, 0);
        try (FileInputStream input = new FileInputStream(fd)) {
            StructStat node = Os.fstat(fd);
            if (!StableFiles.regular(node) || node.st_uid != 0 || node.st_gid != 1000
                    || node.st_size != 0 || (node.st_mode & 07777) != 0644) {
                throw new IOException("untrusted control lock");
            }
            try (FileLock lock = input.getChannel().tryLock(0, Long.MAX_VALUE, true)) {
                if (lock == null) {
                    throw new IOException("store update in progress");
                }
                trustedParents();
                if (!StableFiles.same(node, Os.lstat(lockPath)) || !StableFiles.same(control, enabledControl())) {
                    throw new IOException("master switch changed during publication");
                }
                Os.rename(temporaryPath, registryPath);
            }
        } finally {
            Os.close(fd);
        }
    }

    private boolean trustedFile(StructStat st) {
        return StableFiles.regular(st) && st.st_uid == this.writerUid && st.st_gid == this.writerUid && (st.st_mode & 18) == 0;
    }

    private RegistryProtocol.Document readRegistry() throws Exception {
        trustedParents();
        try {
            StructStat st = Os.lstat(registryPath);
            if (!trustedFile(st) || st.st_size <= 0 || st.st_size > 524288 || !StableFiles.canonical(registryPath)) {
                throw new IOException("untrusted registry");
            }
            String raw = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(readBytes(registryPath, st)))
                    .toString();
            trustedParents();
            try {
                return RegistryProtocol.parse(raw, this.environment, this.writerUid);
            } catch (RegistryProtocol.EnvironmentMismatchException e) {
                if (!e.enabled) {
                    throw new IOException("registry disabled");
                }
                return new RegistryProtocol.Document(true, UUID.randomUUID().toString(), e.entries);
            }
        } catch (ErrnoException e) {
            if (e.errno == OsConstants.ENOENT) {
                return new RegistryProtocol.Document(true, UUID.randomUUID().toString(), Collections.emptyList());
            }
            throw e;
        }
    }

    private static byte[] readBytes(String path, StructStat st) throws Exception {
        FileDescriptor fd = Os.open(path, OsConstants.O_RDONLY | OsConstants.O_CLOEXEC | OsConstants.O_NOFOLLOW, 0);
        try {
            FileInputStream in = new FileInputStream(fd);
            try {
                if (!StableFiles.same(st, Os.fstat(fd))) {
                    throw new IOException("registry changed before read");
                }
                ByteArrayOutputStream out = new ByteArrayOutputStream((int) st.st_size);
                byte[] buf = new byte[8192];
                while (true) {
                    int n = in.read(buf);
                    if (n == -1) {
                        if (out.size() != st.st_size || !StableFiles.same(st, Os.fstat(fd)) || !StableFiles.same(st, Os.lstat(path))) {
                            throw new IOException("registry changed during read");
                        }
                        byte[] bytes = out.toByteArray();
                        in.close();
                        Os.close(fd);
                        return bytes;
                    }
                    if (out.size() + n > 524288) {
                        throw new IOException("registry too large");
                    }
                    out.write(buf, 0, n);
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
            Os.close(fd);
            throw th;
        }
    }

    private void writeAtomic(byte[] bytes, String generation, StructStat control) throws Exception {
        if (bytes.length > 524288) {
            throw new IOException("registry exceeds bound");
        }
        String tmpPath = directory + "/.registry-" + generation + ".tmp";
        boolean created = false;
        try {
            FileDescriptor fd = Os.open(tmpPath, OsConstants.O_WRONLY | OsConstants.O_CREAT | OsConstants.O_EXCL | OsConstants.O_CLOEXEC | OsConstants.O_NOFOLLOW, 384);
            created = true;
            boolean closed = false;
            try {
                FileOutputStream out = new FileOutputStream(fd);
                try {
                    StructStat tmpStat = Os.fstat(fd);
                    if (!trustedFile(tmpStat) || !StableFiles.same(tmpStat, Os.lstat(tmpPath))) {
                        throw new IOException("untrusted temporary file");
                    }
                    out.write(bytes);
                    out.flush();
                    Os.fchmod(fd, 420);
                    Os.fsync(fd);
                    out.close();
                    Os.close(fd);
                    closed = true;
                } catch (Throwable th) {
                    try {
                        out.close();
                    } catch (Throwable suppressed) {
                        th.addSuppressed(suppressed);
                    }
                    throw th;
                }
            } finally {
                if (!closed) {
                    Os.close(fd);
                }
            }
            commitWhileEnabled(tmpPath, control);
            created = false;
            FileDescriptor dirFd = Os.open(directory, OsConstants.O_RDONLY | OsConstants.O_CLOEXEC | OsConstants.O_NOFOLLOW, 0);
            try {
                if (!OsConstants.S_ISDIR(Os.fstat(dirFd).st_mode)) {
                    throw new IOException("registry parent is not a directory");
                }
                Os.fsync(dirFd);
            } finally {
                Os.close(dirFd);
            }
            StructStat regStat = Os.lstat(registryPath);
            if (!trustedFile(regStat) || regStat.st_size != bytes.length || !Arrays.equals(bytes, readBytes(registryPath, regStat))) {
                throw new IOException("registry readback differs");
            }
            trustedParents();
            if (!StableFiles.same(control, enabledControl())) {
                throw new IOException("master switch changed during publication");
            }
        } catch (Throwable th) {
            if (created) {
                try {
                    Os.remove(tmpPath);
                } catch (ErrnoException ignored) {
                }
            }
            if (th instanceof Exception) {
                throw (Exception) th;
            }
            if (th instanceof Error) {
                throw (Error) th;
            }
            throw new IOException("registry write failed", th);
        }
    }
}
