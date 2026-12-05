package android.system;

public final class StructStat {
    public final long st_dev;
    public final long st_ino;
    public final int st_mode;
    public final long st_nlink;
    public final int st_uid;
    public final int st_gid;
    public final long st_size;
    public final StructTimespec st_mtim;
    public final StructTimespec st_ctim;

    public StructStat(
            long st_dev,
            long st_ino,
            int st_mode,
            long st_nlink,
            int st_uid,
            int st_gid,
            long st_size,
            StructTimespec st_mtim,
            StructTimespec st_ctim) {
        this.st_dev = st_dev;
        this.st_ino = st_ino;
        this.st_mode = st_mode;
        this.st_nlink = st_nlink;
        this.st_uid = st_uid;
        this.st_gid = st_gid;
        this.st_size = st_size;
        this.st_mtim = st_mtim;
        this.st_ctim = st_ctim;
    }
}
