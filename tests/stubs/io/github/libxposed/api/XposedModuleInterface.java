package io.github.libxposed.api;

import android.content.pm.ApplicationInfo;

public interface XposedModuleInterface {
    interface ModuleLoadedParam {
        boolean isSystemServer();
    }

    interface SystemServerStartingParam {
        ClassLoader getClassLoader();
    }

    interface PackageReadyParam {
        String getPackageName();
        ApplicationInfo getApplicationInfo();
        ClassLoader getClassLoader();
    }

    default void onModuleLoaded(ModuleLoadedParam param) {}

    default void onSystemServerStarting(SystemServerStartingParam param) {}

    default void onPackageReady(PackageReadyParam param) {}
}
