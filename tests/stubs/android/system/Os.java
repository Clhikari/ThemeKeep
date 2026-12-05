package android.system;

import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

public final class Os {
    public static long sysconf(int name) {
        return name == OsConstants._SC_CLK_TCK ? 100 : -1;
    }

    public static int currentUid = 1000;
    public static int currentEuid = 1000;
    private static Path sandboxRoot;
    private static final Map<String, Meta> metas = new HashMap<>();
    private static final Map<FileDescriptor, OpenHandle> openHandles = new IdentityHashMap<>();
    private static final Map<Integer, Meta> pinnedFiles = new HashMap<>();
    private static int nextPinnedFd = 1000;
    private static long nextIno = 100;

    public static final class Meta {
        public final boolean isDir;
        public int uid;
        public int gid;
        public int mode;
        public final long ino;
        final Map<String, byte[]> attributes = new HashMap<>();
        Path lockBacking;

        Meta(boolean isDir, int uid, int gid, int perm, long ino) {
            this.isDir = isDir;
            this.uid = uid;
            this.gid = gid;
            this.mode = (isDir ? OsConstants.S_IFDIR : OsConstants.S_IFREG) | perm;
            this.ino = ino;
        }
    }

    private static final class OpenHandle {
        final Meta meta;
        final RandomAccessFile holder;

        OpenHandle(Meta meta, RandomAccessFile holder) {
            this.meta = meta;
            this.holder = holder;
        }
    }

    public static void reset(Path root) throws IOException {
        sandboxRoot = root;
        metas.clear();
        openHandles.clear();
        pinnedFiles.clear();
        nextPinnedFd = 1000;
        nextIno = 100;
    }

    public static void putDir(String vpath, int uid, int gid, int perm) throws IOException {
        Path p = toRealPath(vpath);
        Files.createDirectories(p);
        createMeta(vpath, true, uid, gid, perm);
    }

    public static void putFile(String vpath, byte[] data, int uid, int gid, int perm) throws IOException {
        Path p = toRealPath(vpath);
        Files.createDirectories(p.getParent());
        Files.write(p, data);
        createMeta(vpath, false, uid, gid, perm);
    }

    private static Meta createMeta(String path, boolean directory, int uid, int gid, int perm) {
        Meta meta = new Meta(directory, uid, gid, perm, nextIno++);
        Meta parent = metas.get(path.substring(0, path.lastIndexOf('/')));
        if (parent != null && parent.attributes.containsKey("security.selinux")) {
            meta.attributes.put("security.selinux", parent.attributes.get("security.selinux").clone());
        }
        metas.put(path, meta);
        return meta;
    }

    public static void mkdir(String path, int mode) throws ErrnoException {
        try {
            Files.createDirectory(toRealPath(path));
            createMeta(path, true, currentEuid, currentEuid, mode);
        } catch (java.nio.file.FileAlreadyExistsException e) {
            throw new ErrnoException("mkdir", OsConstants.EEXIST);
        } catch (IOException e) {
            throw new ErrnoException("mkdir", OsConstants.ENOENT);
        }
    }

    public static Path toRealPath(String vpath) {
        String rel = vpath.startsWith("/") ? vpath.substring(1) : vpath;
        return sandboxRoot.resolve(rel.replace('/', File.separatorChar));
    }

    public static int getuid() {
        return currentUid;
    }

    public static int geteuid() {
        return currentEuid;
    }

    public static StructStat lstat(String path) throws ErrnoException {
        Meta m = metas.get(path);
        if (m == null || !Files.exists(toRealPath(path))) {
            throw new ErrnoException("lstat", OsConstants.ENOENT);
        }
        long size = 0;
        if (!m.isDir) {
            try {
                size = Files.size(toRealPath(path));
            } catch (IOException e) {
                throw new ErrnoException("lstat", OsConstants.ENOENT);
            }
        }
        return stat(m, size);
    }

    private static StructStat stat(Meta m, long size) {
        StructTimespec ts = new StructTimespec(1700000000L, 0L);
        return new StructStat(1L, m.ino, m.mode, 1L, m.uid, m.gid, size, ts, ts);
    }

    public static FileDescriptor open(String path, int flags, int mode) throws ErrnoException {
        try {
            Meta m = metas.get(path);
            boolean create = (flags & OsConstants.O_CREAT) != 0;
            boolean excl = (flags & OsConstants.O_EXCL) != 0;
            if (m == null) {
                if (!create) {
                    throw new ErrnoException("open", OsConstants.ENOENT);
                }
                Path real = toRealPath(path);
                Files.createDirectories(real.getParent());
                Files.write(real, new byte[0]);
                m = createMeta(path, false, currentUid, currentUid, mode);
            } else if (create && excl) {
                throw new ErrnoException("open", 17);
            }
            if (m.isDir) {
                FileDescriptor fd = new FileDescriptor();
                openHandles.put(fd, new OpenHandle(m, null));
                return fd;
            }
            if ((flags & OsConstants.O_DIRECTORY) != 0) {
                throw new ErrnoException("open", 20);
            }
            String rafMode = ((flags & (OsConstants.O_WRONLY | OsConstants.O_RDWR)) != 0) ? "rw" : "r";
            Path realPath = toRealPath(path);
            // Windows forbids replacing an open RandomAccessFile. POSIX locks follow the
            // inode across renames, so give each lock inode a stable backing file.
            if (path.endsWith(".lock")) {
                if (m.lockBacking == null) {
                    m.lockBacking = Files.createTempFile(sandboxRoot, ".inode-lock-", ".tmp");
                    Files.copy(realPath, m.lockBacking, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
                realPath = m.lockBacking;
            }
            RandomAccessFile raf = new RandomAccessFile(realPath.toFile(), rafMode);
            if ((flags & OsConstants.O_APPEND) != 0) {
                raf.seek(raf.length());
            }
            FileDescriptor fd = raf.getFD();
            openHandles.put(fd, new OpenHandle(m, raf));
            return fd;
        } catch (ErrnoException e) {
            throw e;
        } catch (IOException e) {
            throw new ErrnoException("open", OsConstants.EACCES);
        }
    }

    public static StructStat fstat(FileDescriptor fd) throws ErrnoException {
        OpenHandle h = openHandles.get(fd);
        if (h == null) {
            throw new ErrnoException("fstat", OsConstants.ENOENT);
        }
        try {
            return stat(h.meta, h.holder == null ? 0 : h.holder.length());
        } catch (IOException e) {
            throw new ErrnoException("fstat", 9);
        }
    }

    public static void close(FileDescriptor fd) throws ErrnoException {
        OpenHandle h = openHandles.remove(fd);
        if (h != null && h.holder != null) {
            try {
                h.holder.close();
            } catch (IOException e) {
                throw new ErrnoException("close", 5);
            }
        }
    }

    public static void fchmod(FileDescriptor fd, int mode) throws ErrnoException {
        OpenHandle h = openHandles.get(fd);
        if (h == null) {
            throw new ErrnoException("fchmod", 9);
        }
        h.meta.mode = (h.meta.mode & OsConstants.S_IFMT) | (mode & 07777);
    }

    public static void fchown(FileDescriptor fd, int uid, int gid) throws ErrnoException {
        OpenHandle h = openHandles.get(fd);
        if (h == null) {
            throw new ErrnoException("fchown", 9);
        }
        if (uid >= 0) h.meta.uid = uid;
        if (gid >= 0) h.meta.gid = gid;
    }

    public static int pinDescriptor(FileDescriptor fd) throws IOException {
        OpenHandle handle = openHandles.get(fd);
        if (handle == null) throw new IOException("unknown test descriptor");
        int pinned = nextPinnedFd++;
        pinnedFiles.put(pinned, handle.meta);
        return pinned;
    }

    public static void releaseDescriptor(int pinned) {
        pinnedFiles.remove(pinned);
    }

    private static Meta xattrTarget(String path) {
        String prefix = "/proc/self/fd/";
        if (path.startsWith(prefix)) {
            return pinnedFiles.get(Integer.parseInt(path.substring(prefix.length())));
        }
        return metas.get(path);
    }

    public static byte[] getxattr(String path, String name) throws ErrnoException {
        Meta m = xattrTarget(path);
        if (m == null) throw new ErrnoException("getxattr", OsConstants.ENOENT);
        byte[] value = m.attributes.get(name);
        if (value == null) throw new ErrnoException("getxattr", 61);
        return value.clone();
    }

    public static void setxattr(String path, String name, byte[] value, int flags) throws ErrnoException {
        Meta m = xattrTarget(path);
        if (m == null) throw new ErrnoException("setxattr", OsConstants.ENOENT);
        m.attributes.put(name, value.clone());
    }

    public static void fsync(FileDescriptor fd) throws ErrnoException {}

    public static void rename(String oldPath, String newPath) throws ErrnoException {
        Meta m = metas.get(oldPath);
        if (m == null) {
            throw new ErrnoException("rename", OsConstants.ENOENT);
        }
        try {
            Path dst = toRealPath(newPath);
            Files.move(toRealPath(oldPath), dst, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            metas.remove(oldPath);
            metas.put(newPath, m);
            if (m.isDir) {
                for (String path : new java.util.ArrayList<>(metas.keySet())) {
                    if (path.startsWith(oldPath + "/")) {
                        metas.put(newPath + path.substring(oldPath.length()), metas.remove(path));
                    }
                }
            }
        } catch (IOException e) {
            throw new ErrnoException("rename", 5);
        }
    }

    public static void remove(String path) throws ErrnoException {
        Meta m = metas.get(path);
        if (m == null) {
            throw new ErrnoException("remove", OsConstants.ENOENT);
        }
        try {
            Files.deleteIfExists(toRealPath(path));
            metas.remove(path);
        } catch (IOException e) {
            throw new ErrnoException("remove", 5);
        }
    }

    public static int pread(FileDescriptor fd, byte[] bytes, int byteOffset, int byteCount, long offset) throws ErrnoException {
        OpenHandle h = openHandles.get(fd);
        if (h == null || !(h.holder instanceof RandomAccessFile)) {
            throw new ErrnoException("pread", 9);
        }
        try {
            RandomAccessFile raf = (RandomAccessFile) h.holder;
            long saved = raf.getFilePointer();
            raf.seek(offset);
            int n = raf.read(bytes, byteOffset, byteCount);
            raf.seek(saved);
            return n;
        } catch (IOException e) {
            throw new ErrnoException("pread", 5);
        }
    }

    public static int write(FileDescriptor fd, byte[] bytes, int byteOffset, int byteCount) throws ErrnoException {
        OpenHandle h = openHandles.get(fd);
        if (h == null || !(h.holder instanceof RandomAccessFile)) {
            throw new ErrnoException("write", 9);
        }
        try {
            ((RandomAccessFile) h.holder).write(bytes, byteOffset, byteCount);
            return byteCount;
        } catch (IOException e) {
            throw new ErrnoException("write", 5);
        }
    }
}
