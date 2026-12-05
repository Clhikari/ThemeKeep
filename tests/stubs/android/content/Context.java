package android.content;

import android.content.pm.PackageManager;

public class Context {
    public PackageManager pm = new PackageManager();

    public PackageManager getPackageManager() {
        return this.pm;
    }
}
