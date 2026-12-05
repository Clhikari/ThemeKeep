package android.content.pm;

import java.util.HashMap;
import java.util.Map;

public class PackageManager {
    public static class NameNotFoundException extends Exception {
        public NameNotFoundException(String name) {
            super(name);
        }
    }

    private final Map<String, ApplicationInfo> packages = new HashMap<>();

    public void putPackage(String name, ApplicationInfo info) {
        this.packages.put(name, info);
    }

    public ApplicationInfo getApplicationInfo(String packageName, int flags) throws NameNotFoundException {
        ApplicationInfo info = this.packages.get(packageName);
        if (info == null) {
            throw new NameNotFoundException(packageName);
        }
        return info;
    }
}
