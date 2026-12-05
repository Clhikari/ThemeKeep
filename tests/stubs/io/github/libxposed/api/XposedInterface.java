package io.github.libxposed.api;

import java.util.List;

public interface XposedInterface {
    int API_102 = 102;

    enum ExceptionMode {
        DEFAULT,
        PASSTHROUGH
    }

    interface HookHandle {
        void unhook();
    }

    interface HookBuilder {
        HookBuilder setId(String id);
        HookBuilder setExceptionMode(ExceptionMode mode);
        HookHandle intercept(Hooker hooker);
    }

    interface Hooker {
        Object intercept(Chain chain) throws Throwable;
    }

    interface Chain {
        Object getThisObject();
        List<Object> getArgs();
        Object getArg(int index);
        Object proceed() throws Throwable;
        Object proceed(Object[] args) throws Throwable;
    }
}
