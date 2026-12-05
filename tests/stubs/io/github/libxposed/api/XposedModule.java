package io.github.libxposed.api;

import java.lang.reflect.Executable;
import java.util.ArrayList;
import java.util.List;

public abstract class XposedModule implements XposedInterface, XposedModuleInterface {
    public static long frameworkVersionCode = 3114L;
    public final List<String> logs = new ArrayList<>();
    public final List<String> hookedIds = new ArrayList<>();

    public long getFrameworkVersionCode() {
        return frameworkVersionCode;
    }

    public void log(int priority, String tag, String msg) {
        logs.add(priority + ":" + msg);
    }

    public boolean deoptimize(Executable method) {
        return true;
    }

    public HookBuilder hook(Executable method) {
        return new HookBuilder() {
            private String id;

            @Override
            public HookBuilder setId(String id) {
                this.id = id;
                return this;
            }

            @Override
            public HookBuilder setExceptionMode(ExceptionMode mode) {
                return this;
            }

            @Override
            public HookHandle intercept(Hooker hooker) {
                hookedIds.add(this.id);
                return () -> {};
            }
        };
    }
}
