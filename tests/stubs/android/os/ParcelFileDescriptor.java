package android.os;

import android.system.Os;
import java.io.Closeable;
import java.io.FileDescriptor;
import java.io.IOException;

public final class ParcelFileDescriptor implements Closeable {
    private final int fd;

    private ParcelFileDescriptor(int fd) {
        this.fd = fd;
    }

    public static ParcelFileDescriptor dup(FileDescriptor original) throws IOException {
        return new ParcelFileDescriptor(Os.pinDescriptor(original));
    }

    public int getFd() {
        return fd;
    }

    @Override
    public void close() {
        Os.releaseDescriptor(fd);
    }
}
