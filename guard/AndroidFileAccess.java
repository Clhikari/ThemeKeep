package dev.themekeep.guard;

import android.content.Context;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import dev.themekeep.shared.RegistryProtocol;
import dev.themekeep.shared.ThemeSystemIdentity;

public final class AndroidFileAccess implements UniversalGuardPolicy.Files {
    public static final String CONFIG = ThemeSystemIdentity.CONFIG_PATH;
    public static final String CONFIG_DIR = ThemeSystemIdentity.CONFIG_DIR;
    public static final String REGISTRY = ThemeSystemIdentity.REGISTRY_PATH;
    public static final String REGISTRY_DIR = ThemeSystemIdentity.REGISTRY_DIR;
    private static final String[] FRAMEWORK_CANDIDATES = ThemeSystemIdentity.FRAMEWORK_CANDIDATES;
    private static final long MAX_FRAMEWORK_BYTES = GuardPolicy.MAX_FILE_BYTES;
    private final Context systemContext;
    private int writerUid;

    public AndroidFileAccess(Context context) {
        this.systemContext = context;
    }

    @Override
    public int expectedWriterUid() throws Exception {
        if (writerUid == 0) {
            try {
                writerUid = ThemeSystemIdentity.resolveThemeManagerUid(systemContext, true);
            } catch (Exception e) {
                throw new AccessException(CONFIG_DIR, "validate", e);
            }
        }
        return writerUid;
    }

    public static final class AccessException extends IOException {
        public final String accessOperation;
        public final String resource;

        public AccessException(String str, String str2, Exception exc) {
            super("attributed file access", exc);
            this.resource = str;
            this.accessOperation = str2;
        }
    }

    @Override
    public UniversalGuardPolicy.Snapshot readRegistry() throws Exception {
        int uid = expectedWriterUid();
        String directory = ThemeSystemIdentity.registryDirForUid(uid);
        String path = ThemeSystemIdentity.registryPathForUid(uid);
        StructStat parent;
        StructStat dir;
        StructStat file;
        try {
            parent = lstat(CONFIG_DIR);
            if (!OsConstants.S_ISDIR(parent.st_mode) || parent.st_uid != 0
                    || (parent.st_mode & 0022) != 0 || !canonical(CONFIG_DIR)) {
                throw rejected(CONFIG_DIR, "untrusted registry parent");
            }
            dir = lstat(directory);
            if (!OsConstants.S_ISDIR(dir.st_mode) || dir.st_uid != uid || dir.st_gid != uid
                    || (dir.st_mode & 0022) != 0 || !canonical(directory)) {
                throw rejected(directory, "untrusted registry directory");
            }
            file = lstat(path);
        } catch (AccessException e) {
            if (missing(e)) {
                return null;
            }
            throw e;
        }
        if (!regular(file) || file.st_uid != uid || file.st_gid != uid || (file.st_mode & 0022) != 0
                || file.st_size <= 0 || file.st_size > RegistryProtocol.MAX_REGISTRY_BYTES || !canonical(path)) {
            throw rejected(path, "untrusted registry file");
        }
        FileDescriptor fd = open(path);
        try (TrackedInput in = new TrackedInput(fd, path)) {
            if (!same(file, fstat(fd, path))) {
                throw rejected(path, "registry replaced before read");
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream((int) file.st_size);
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) {
                if (count > file.st_size - output.size() || Thread.currentThread().isInterrupted()) {
                    throw rejected(path, "registry read interrupted or oversized");
                }
                output.write(buffer, 0, count);
            }
            if (output.size() != file.st_size || !same(file, fstat(fd, path))
                    || !same(file, lstat(path)) || !same(dir, lstat(directory))
                    || !same(parent, lstat(CONFIG_DIR)) || !canonical(path)) {
                throw rejected(path, "registry changed during read");
            }
            return new UniversalGuardPolicy.Snapshot(decode(output.toByteArray(), path), identity(file));
        } finally {
            close(fd, path);
        }
    }

    @Override // dev.themekeep.guard.UniversalGuardPolicy.Files
    public UniversalGuardPolicy.Digest stableDigest(String str, List<Long> list) throws Exception {
        String strHashFile;
        if (!RegistryProtocol.permittedPath(str) || !canonical(str)) {
            return null;
        }
        StructStat structStatLstat = lstat(str);
        if (!regular(structStatLstat) || structStatLstat.st_size <= 0 || structStatLstat.st_size > 536870912 || !list.contains(Long.valueOf(structStatLstat.st_size)) || (strHashFile = hashFile(str, structStatLstat)) == null) {
            return null;
        }
        return new UniversalGuardPolicy.Digest(structStatLstat.st_size, strHashFile);
    }

    static final class HashDeadline {
        private final long deadlineUptimeMs = SystemClock.uptimeMillis() + 15000;

        HashDeadline() {
        }

        void check(String str) throws AccessException {
            if (SystemClock.uptimeMillis() > this.deadlineUptimeMs) {
                throw AndroidFileAccess.rejected(str, "hash timeout");
            }
        }
    }

    private static String hashFile(String str, StructStat structStat) throws Exception {
        HashDeadline hashDeadline = new HashDeadline();
        FileDescriptor fileDescriptorOpen = open(str);
        Throwable th = null;
        try {
            try {
                TrackedInput trackedInput = new TrackedInput(fileDescriptorOpen, str);
                try {
                    if (!same(structStat, fstat(fileDescriptorOpen, str))) {
                        trackedInput.close();
                        close(fileDescriptorOpen, str);
                        return null;
                    }
                    MessageDigest messageDigestSha256 = sha256(str);
                    byte[] bArr = new byte[GuardPolicy.MAX_CONFIG_BYTES];
                    long j = 0;
                    while (true) {
                        int i = trackedInput.read(bArr);
                        if (i == -1) {
                            if (j == structStat.st_size && same(structStat, fstat(fileDescriptorOpen, str)) && same(structStat, lstat(str)) && canonical(str)) {
                                String strHex = hex(messageDigestSha256.digest());
                                trackedInput.close();
                                close(fileDescriptorOpen, str);
                                return strHex;
                            }
                            trackedInput.close();
                            close(fileDescriptorOpen, str);
                            return null;
                        }
                        j += (long) i;
                        if (j > structStat.st_size) {
                            throw rejected(str, "hash length bound");
                        }
                        hashDeadline.check(str);
                        if (Thread.currentThread().isInterrupted()) {
                            throw rejected(str, "hash interrupted");
                        }
                        messageDigestSha256.update(bArr, 0, i);
                    }
                } catch (Throwable th2) {
                    try {
                        trackedInput.close();
                    } catch (Throwable th3) {
                        th2.addSuppressed(th3);
                    }
                    throw th2;
                }
            } catch (Error | Exception e) {
                throw e;
            }
        } catch (Throwable th4) {
            try {
                close(fileDescriptorOpen, str);
            } catch (AccessException e2) {
                if (0 == 0) {
                    throw e2;
                }
                th.addSuppressed(e2);
            }
            throw th4;
        }
    }

    private static String identity(StructStat structStat) {
        return structStat.st_dev + ":" + structStat.st_ino + ":" + structStat.st_size + ":" + structStat.st_mode + ":" + structStat.st_uid + ":" + structStat.st_gid + ":" + structStat.st_nlink + ":" + structStat.st_mtim.tv_sec + ":" + structStat.st_mtim.tv_nsec + ":" + structStat.st_ctim.tv_sec + ":" + structStat.st_ctim.tv_nsec;
    }

    @Override // dev.themekeep.guard.GuardPolicy.FileAccess
    public String readTrustedConfig() throws Exception {
        Throwable th = null;
        try {
            StructStat structStatLstat = lstat(CONFIG_DIR);
            if (!OsConstants.S_ISDIR(structStatLstat.st_mode) || structStatLstat.st_uid != 0 || (structStatLstat.st_mode & 18) != 0 || !canonical(CONFIG_DIR)) {
                throw rejected(CONFIG_DIR, "untrusted directory");
            }
            try {
                StructStat structStatLstat2 = lstat(CONFIG);
                if (!regular(structStatLstat2) || structStatLstat2.st_uid != 0 || (structStatLstat2.st_mode & 18) != 0 || structStatLstat2.st_size <= 0 || structStatLstat2.st_size > 65536 || !canonical(CONFIG)) {
                    throw rejected(CONFIG, "untrusted config");
                }
                FileDescriptor fileDescriptorOpen = open(CONFIG);
                try {
                    try {
                        TrackedInput trackedInput = new TrackedInput(fileDescriptorOpen, CONFIG);
                        try {
                            if (!same(structStatLstat2, fstat(fileDescriptorOpen, CONFIG))) {
                                throw rejected(CONFIG, "config changed before read");
                            }
                            ByteArrayOutputStream byteArrayOutputStream = new ByteArrayOutputStream((int) structStatLstat2.st_size);
                            byte[] bArr = new byte[4096];
                            while (true) {
                                int i = trackedInput.read(bArr);
                                if (i == -1) {
                                    if (byteArrayOutputStream.size() != structStatLstat2.st_size || !same(structStatLstat2, fstat(fileDescriptorOpen, CONFIG)) || !same(structStatLstat2, lstat(CONFIG))) {
                                        throw rejected(CONFIG, "config changed during read");
                                    }
                                    if (!same(structStatLstat, lstat(CONFIG_DIR))) {
                                        throw rejected(CONFIG_DIR, "config changed during read");
                                    }
                                    String strDecode = decode(byteArrayOutputStream.toByteArray(), CONFIG);
                                    trackedInput.close();
                                    close(fileDescriptorOpen, CONFIG);
                                    return strDecode;
                                }
                                if (byteArrayOutputStream.size() + i > 65536) {
                                    throw rejected(CONFIG, "oversized config");
                                }
                                byteArrayOutputStream.write(bArr, 0, i);
                            }
                        } catch (Throwable th2) {
                            try {
                                trackedInput.close();
                            } catch (Throwable th3) {
                                th2.addSuppressed(th3);
                            }
                            throw th2;
                        }
                    } catch (Error | Exception e) {
                        throw e;
                    }
                } catch (Throwable th4) {
                    try {
                        close(fileDescriptorOpen, CONFIG);
                    } catch (AccessException e2) {
                        if (0 != 0) {
                            th.addSuppressed(e2);
                        } else {
                            throw e2;
                        }
                    }
                    throw th4;
                }
            } catch (AccessException e3) {
                if (missing(e3)) {
                    return null;
                }
                throw e3;
            }
        } catch (AccessException e4) {
            if (missing(e4)) {
                return null;
            }
            throw e4;
        }
    }

    @Override // dev.themekeep.guard.GuardPolicy.FileAccess
    public String stableSha256(String str, long j) throws Exception {
        Throwable th = null;
        if (GuardPolicy.permittedPath(str) && canonical(str)) {
            long j2 = 0;
            if (j > 0 && j <= GuardPolicy.MAX_FILE_BYTES) {
                StructStat structStatLstat = lstat(str);
                if (regular(structStatLstat) && structStatLstat.st_size == j) {
                    FileDescriptor fileDescriptorOpen = open(str);
                    try {
                        try {
                            TrackedInput trackedInput = new TrackedInput(fileDescriptorOpen, str);
                            try {
                                if (!same(structStatLstat, fstat(fileDescriptorOpen, str))) {
                                    trackedInput.close();
                                    close(fileDescriptorOpen, str);
                                    return null;
                                }
                                MessageDigest messageDigestSha256 = sha256(str);
                                byte[] bArr = new byte[32768];
                                while (true) {
                                    int i = trackedInput.read(bArr);
                                    if (i == -1) {
                                        if (j2 == j && same(structStatLstat, fstat(fileDescriptorOpen, str)) && same(structStatLstat, lstat(str)) && canonical(str)) {
                                            String strHex = hex(messageDigestSha256.digest());
                                            trackedInput.close();
                                            close(fileDescriptorOpen, str);
                                            return strHex;
                                        }
                                        trackedInput.close();
                                        close(fileDescriptorOpen, str);
                                        return null;
                                    }
                                    j2 += (long) i;
                                    if (j2 > j) {
                                        trackedInput.close();
                                        close(fileDescriptorOpen, str);
                                        return null;
                                    }
                                    messageDigestSha256.update(bArr, 0, i);
                                }
                            } catch (Throwable th2) {
                                try {
                                    trackedInput.close();
                                } catch (Throwable th3) {
                                    th2.addSuppressed(th3);
                                }
                                throw th2;
                            }
                        } catch (Error | Exception e) {
                            throw e;
                        }
                    } catch (Throwable th4) {
                        try {
                            close(fileDescriptorOpen, str);
                        } catch (AccessException e2) {
                            if (0 == 0) {
                                throw e2;
                            }
                            th.addSuppressed(e2);
                        }
                        throw th4;
                    }
                }
            }
        }
        return null;
    }

    /** Computes the SHA-256 digest of the runtime MIUI/HyperOS framework jar. */
    public static String frameworkSha256() throws Exception {
        for (String str : FRAMEWORK_CANDIDATES) {
            try {
                StructStat structStatLstat = lstat(str);
                return hashFrameworkFile(str, structStatLstat);
            } catch (AccessException e) {
                if (!missing(e)) {
                    throw e;
                }
            }
        }
        throw rejected(FRAMEWORK_CANDIDATES[0], "framework identity");
    }

    private static String hashFrameworkFile(String str, StructStat structStat) throws Exception {
        if (!regular(structStat) || structStat.st_size <= 0 || structStat.st_size > MAX_FRAMEWORK_BYTES) {
            throw rejected(str, "framework identity");
        }
        FileDescriptor fileDescriptorOpen = open(str);
        Throwable th = null;
        long j = 0;
        try {
            try {
                TrackedInput trackedInput = new TrackedInput(fileDescriptorOpen, str);
                try {
                    if (!same(structStat, fstat(fileDescriptorOpen, str))) {
                        throw rejected(str, "framework changed");
                    }
                    MessageDigest messageDigestSha256 = sha256(str);
                    byte[] bArr = new byte[32768];
                    while (true) {
                        int i = trackedInput.read(bArr);
                        if (i == -1) {
                            if (j != structStat.st_size || !same(structStat, fstat(fileDescriptorOpen, str)) || !same(structStat, lstat(str))) {
                                throw rejected(str, "framework changed");
                            }
                            String strHex = hex(messageDigestSha256.digest());
                            trackedInput.close();
                            close(fileDescriptorOpen, str);
                            return strHex;
                        }
                        j += (long) i;
                        if (j > structStat.st_size) {
                            throw rejected(str, "framework changed");
                        }
                        messageDigestSha256.update(bArr, 0, i);
                    }
                } catch (Throwable th2) {
                    try {
                        trackedInput.close();
                    } catch (Throwable th3) {
                        th2.addSuppressed(th3);
                    }
                    throw th2;
                }
            } catch (Error | Exception e) {
                throw e;
            }
        } catch (Throwable th4) {
            try {
                close(fileDescriptorOpen, str);
            } catch (AccessException e2) {
                if (0 != 0) {
                    th.addSuppressed(e2);
                } else {
                    throw e2;
                }
            }
            throw th4;
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static AccessException rejected(String str, String str2) {
        return new AccessException(str, "validate", new IOException(str2));
    }

    private static boolean missing(AccessException accessException) {
        return (accessException.getCause() instanceof ErrnoException) && ((ErrnoException) accessException.getCause()).errno == OsConstants.ENOENT;
    }

    private static StructStat lstat(String str) throws AccessException {
        try {
            return Os.lstat(str);
        } catch (Exception e) {
            throw new AccessException(str, "lstat", e);
        }
    }

    private static StructStat fstat(FileDescriptor fileDescriptor, String str) throws AccessException {
        try {
            return Os.fstat(fileDescriptor);
        } catch (Exception e) {
            throw new AccessException(str, "fstat", e);
        }
    }

    private static FileDescriptor open(String str) throws AccessException {
        try {
            return Os.open(str, OsConstants.O_RDONLY | OsConstants.O_CLOEXEC | OsConstants.O_NOFOLLOW, 0);
        } catch (Exception e) {
            throw new AccessException(str, "open", e);
        }
    }

    private static void close(FileDescriptor fileDescriptor, String str) throws AccessException {
        try {
            Os.close(fileDescriptor);
        } catch (Exception e) {
            throw new AccessException(str, "close", e);
        }
    }

    private static final class TrackedInput implements AutoCloseable {
        private final String path;
        private final FileInputStream stream;

        TrackedInput(FileDescriptor fileDescriptor, String str) throws AccessException {
            this.path = str;
            try {
                this.stream = new FileInputStream(fileDescriptor);
            } catch (Exception e) {
                throw new AccessException(str, "open", e);
            }
        }

        int read(byte[] bArr) throws AccessException {
            try {
                return this.stream.read(bArr);
            } catch (Exception e) {
                throw new AccessException(this.path, "read", e);
            }
        }

        @Override // java.lang.AutoCloseable
        public void close() throws AccessException {
            try {
                this.stream.close();
            } catch (Exception e) {
                throw new AccessException(this.path, "close", e);
            }
        }
    }

    private static String decode(byte[] bArr, String str) throws AccessException {
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bArr)).toString();
        } catch (Exception e) {
            throw new AccessException(str, "decode_utf8", e);
        }
    }

    private static MessageDigest sha256(String str) throws AccessException {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (Exception e) {
            throw new AccessException(str, "digest_init", e);
        }
    }

    private static boolean canonical(String str) throws AccessException {
        try {
            return new File(str).getCanonicalPath().equals(str);
        } catch (Exception e) {
            throw new AccessException(str, "canonical", e);
        }
    }

    private static boolean regular(StructStat structStat) {
        return OsConstants.S_ISREG(structStat.st_mode) && structStat.st_nlink == 1;
    }

    private static boolean same(StructStat structStat, StructStat structStat2) {
        return structStat.st_dev == structStat2.st_dev && structStat.st_ino == structStat2.st_ino && structStat.st_size == structStat2.st_size && structStat.st_mode == structStat2.st_mode && structStat.st_uid == structStat2.st_uid && structStat.st_gid == structStat2.st_gid && structStat.st_nlink == structStat2.st_nlink && structStat.st_mtim.tv_sec == structStat2.st_mtim.tv_sec && structStat.st_mtim.tv_nsec == structStat2.st_mtim.tv_nsec && structStat.st_ctim.tv_sec == structStat2.st_ctim.tv_sec && structStat.st_ctim.tv_nsec == structStat2.st_ctim.tv_nsec;
    }

    private static String hex(byte[] bArr) {
        return ThemeSystemIdentity.toHex(bArr);
    }
}
