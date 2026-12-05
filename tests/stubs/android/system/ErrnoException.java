package android.system;

public class ErrnoException extends Exception {
    public final int errno;
    public final String functionName;

    public ErrnoException(String functionName, int errno) {
        super(functionName + " failed: errno=" + errno);
        this.functionName = functionName;
        this.errno = errno;
    }
}
