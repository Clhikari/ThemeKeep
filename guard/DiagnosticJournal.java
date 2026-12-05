package dev.themekeep.guard;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import dev.themekeep.shared.ThemeSystemIdentity;
import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public final class DiagnosticJournal {
    public static final String DIRECTORY = ThemeSystemIdentity.DIAGNOSTICS_DIR;
    public static final int MAX_BYTES = 524288;
    public static final int MAX_LINE_BYTES = 16384;
    public static final String PROBE_DIRECTORY = ThemeSystemIdentity.DIAGNOSTICS_PROBE_DIR;
    private final String directory;
    private final int maxBytes;
    private static final String[] NAMES = {"events.jsonl", "events.1.jsonl", "events.2.jsonl"};
    private static final Object WRITE_LOCK = new Object();

    public DiagnosticJournal() {
        this(DIRECTORY, 524288);
    }

    public DiagnosticJournal(String str, int i) {
        if (!DIRECTORY.equals(str) && !PROBE_DIRECTORY.equals(str)) {
            throw new IllegalArgumentException("unsupported journal directory");
        }
        if (i < 1024 || i > 524288) {
            throw new IllegalArgumentException("invalid journal bound");
        }
        this.directory = str;
        this.maxBytes = i;
    }

    public synchronized void append(String str) throws Exception {
        if (str != null) {
            if (str.length() >= 2 && str.charAt(0) == '{' && str.charAt(str.length() - 1) == '}' && str.indexOf(10) < 0 && str.indexOf(13) < 0) {
                if (str.length() > 16384) {
                    throw new IOException("journal record bound");
                }
                byte[] bytes = (str + "\n").getBytes(StandardCharsets.UTF_8);
                if (bytes.length > 16384 || bytes.length > this.maxBytes) {
                    throw new IOException("journal record bound");
                }
                synchronized (WRITE_LOCK) {
                    appendLocked(bytes);
                }
                return;
            }
        }
        throw new IOException("journal requires one JSON object line");
    }

    /* JADX WARN: Code duplicated, block: B:59:0x0129  */
    private void appendLocked(byte[] bArr) throws Exception {
        int i;
        if (Os.getuid() != 1000 || Os.geteuid() != 1000) {
            throw new IOException("journal writer uid");
        }
        StructStat structStatCheckedDirectory = checkedDirectory(AndroidFileAccess.CONFIG_DIR, 0, -1, false);
        StructStat structStatCheckedDirectory2 = checkedDirectory(DIRECTORY, 1000, 1000, true);
        StructStat structStatCheckedDirectory3 = DIRECTORY.equals(this.directory) ? structStatCheckedDirectory2 : checkedDirectory(this.directory, 1000, 1000, true);
        FileDescriptor fileDescriptorOpen = Os.open(this.directory, OsConstants.O_RDONLY | OsConstants.O_NOFOLLOW | OsConstants.O_CLOEXEC, 0);
        try {
            if (!sameNode(structStatCheckedDirectory3, Os.fstat(fileDescriptorOpen))) {
                throw new IOException("journal directory replaced");
            }
            verifyParents(structStatCheckedDirectory, structStatCheckedDirectory2, structStatCheckedDirectory3);
            int length = NAMES.length;
            StructStat[] structStatArr = new StructStat[length];
            for (int i2 = 0; i2 < length; i2++) {
                structStatArr[i2] = checkedFile(path(i2));
            }
            StructStat structStat = structStatArr[0];
            if (structStat != null && structStat.st_size + ((long) bArr.length) + 1 > this.maxBytes) {
                if (structStatArr[2] != null) {
                    Os.remove(path(2));
                }
                if (structStatArr[1] != null) {
                    Os.rename(path(1), path(2));
                }
                Os.rename(path(0), path(1));
                Os.fsync(fileDescriptorOpen);
                structStatArr[0] = null;
            }
            verifyParents(structStatCheckedDirectory, structStatCheckedDirectory2, structStatCheckedDirectory3);
            boolean z = structStatArr[0] == null;
            int i3 = OsConstants.O_RDWR | OsConstants.O_APPEND | OsConstants.O_NOFOLLOW | OsConstants.O_CLOEXEC;
            if (z) {
                i3 |= OsConstants.O_CREAT | OsConstants.O_EXCL;
            }
            FileDescriptor fileDescriptorOpen2 = Os.open(path(0), i3, 384);
            try {
                StructStat structStatFstat = Os.fstat(fileDescriptorOpen2);
                validateFile(structStatFstat);
                if ((!z && !sameFile(structStatArr[0], structStatFstat)) || (z && structStatFstat.st_size != 0)) {
                    throw new IOException("journal file replaced");
                }
                StructStat structStatCheckedFile = checkedFile(path(0));
                if (structStatCheckedFile == null || !sameFile(structStatFstat, structStatCheckedFile)) {
                    throw new IOException("journal path replaced");
                }
                verifyParents(structStatCheckedDirectory, structStatCheckedDirectory2, structStatCheckedDirectory3);
                if (structStatFstat.st_size > 0) {
                    byte[] bArr2 = new byte[1];
                    if (Os.pread(fileDescriptorOpen2, bArr2, 0, 1, structStatFstat.st_size - 1) != 1) {
                        throw new IOException("journal tail read");
                    }
                    if (bArr2[0] != 10) {
                        i = 1;
                    } else {
                        i = 0;
                    }
                } else {
                    i = 0;
                }
                if (structStatFstat.st_size + ((long) bArr.length) + ((long) i) > this.maxBytes) {
                    throw new IOException("journal file bound");
                }
                if (i != 0) {
                    writeFully(fileDescriptorOpen2, new byte[]{10});
                }
                writeFully(fileDescriptorOpen2, bArr);
                Os.fsync(fileDescriptorOpen2);
                StructStat structStatFstat2 = Os.fstat(fileDescriptorOpen2);
                validateFile(structStatFstat2);
                if (!sameNode(structStatFstat, structStatFstat2) || structStatFstat2.st_size > this.maxBytes) {
                    throw new IOException("journal file changed");
                }
                if (z) {
                    Os.fsync(fileDescriptorOpen);
                }
                Os.close(fileDescriptorOpen2);
                Os.close(fileDescriptorOpen);
            } catch (Throwable th) {
                Os.close(fileDescriptorOpen2);
                throw th;
            }
        } catch (Throwable th2) {
            Os.close(fileDescriptorOpen);
            throw th2;
        }
    }

    private void verifyParents(StructStat structStat, StructStat structStat2, StructStat structStat3) throws Exception {
        if (!sameNode(structStat, checkedDirectory(AndroidFileAccess.CONFIG_DIR, 0, -1, false)) || !sameNode(structStat2, checkedDirectory(DIRECTORY, 1000, 1000, true)) || !sameNode(structStat3, checkedDirectory(this.directory, 1000, 1000, true))) {
            throw new IOException("journal parent replaced");
        }
    }

    private StructStat checkedFile(String str) throws Exception {
        try {
            StructStat structStatLstat = Os.lstat(str);
            validateFile(structStatLstat);
            if (new File(str).getCanonicalPath().equals(str)) {
                return structStatLstat;
            }
            throw new IOException("journal file alias");
        } catch (ErrnoException e) {
            if (e.errno == OsConstants.ENOENT) {
                return null;
            }
            throw e;
        }
    }

    private void validateFile(StructStat structStat) throws IOException {
        if (!OsConstants.S_ISREG(structStat.st_mode) || structStat.st_nlink != 1 || structStat.st_uid != 1000 || structStat.st_gid != 1000 || (structStat.st_mode & 4095) != 384 || structStat.st_size < 0 || structStat.st_size > this.maxBytes) {
            throw new IOException("untrusted journal file");
        }
    }

    private static StructStat checkedDirectory(String str, int i, int i2, boolean z) throws Exception {
        StructStat structStatLstat = Os.lstat(str);
        if (OsConstants.S_ISDIR(structStatLstat.st_mode) && structStatLstat.st_uid == i && (i2 < 0 || structStatLstat.st_gid == i2)) {
            int i3 = structStatLstat.st_mode;
            if (!z ? (i3 & 18) == 0 : (i3 & 4095) == 448) {
                if (new File(str).getCanonicalPath().equals(str)) {
                    return structStatLstat;
                }
            }
        }
        throw new IOException("untrusted journal directory");
    }

    private static void writeFully(FileDescriptor fileDescriptor, byte[] bArr) throws Exception {
        int i = 0;
        while (i < bArr.length) {
            int iWrite = Os.write(fileDescriptor, bArr, i, bArr.length - i);
            if (iWrite <= 0) {
                throw new IOException("journal write made no progress");
            }
            i += iWrite;
        }
    }

    private String path(int i) {
        return this.directory + "/" + NAMES[i];
    }

    private static boolean sameNode(StructStat structStat, StructStat structStat2) {
        return structStat.st_dev == structStat2.st_dev && structStat.st_ino == structStat2.st_ino && structStat.st_mode == structStat2.st_mode && structStat.st_uid == structStat2.st_uid && structStat.st_gid == structStat2.st_gid && structStat.st_nlink == structStat2.st_nlink;
    }

    private static boolean sameFile(StructStat structStat, StructStat structStat2) {
        return sameNode(structStat, structStat2) && structStat.st_size == structStat2.st_size && structStat.st_mtim.tv_sec == structStat2.st_mtim.tv_sec && structStat.st_mtim.tv_nsec == structStat2.st_mtim.tv_nsec && structStat.st_ctim.tv_sec == structStat2.st_ctim.tv_sec && structStat.st_ctim.tv_nsec == structStat2.st_ctim.tv_nsec;
    }
}
