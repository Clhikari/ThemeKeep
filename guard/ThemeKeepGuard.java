package dev.themekeep.guard;

import android.content.Context;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicLong;
import dev.themekeep.shared.ProcessSession;
import dev.themekeep.shared.RegistryProtocol;

public final class ThemeKeepGuard extends XposedModule {
    private DiagnosticEvents events;
    private boolean installed;
    private final AtomicLong matched = new AtomicLong();
    private final AtomicLong sequence = new AtomicLong();
    private final ThreadLocal<Cycle> currentCycle = new ThreadLocal<>();
    private final Map<Object, Cycle> cycles = Collections.synchronizedMap(new WeakHashMap());

    private static final class Cycle {
        int details;
        int dropped;
        long dynamic;
        long errors;
        final String id;
        Map<?, ?> invalid;
        long matched;
        final long started = SystemClock.elapsedRealtime();
        final long awakeStarted = SystemClock.uptimeMillis();
        final Set<String> nativeSeen = new HashSet();

        Cycle(String str) {
            this.id = str;
        }
    }

    public void onModuleLoaded(XposedModuleInterface.ModuleLoadedParam moduleLoadedParam) {
        if (moduleLoadedParam.isSystemServer()) {
            safeLog(4, "MODULE_LOADED v1.0.0: system-server entry instantiated; awaiting system-start callback");
        }
    }

    public void onSystemServerStarting(XposedModuleInterface.SystemServerStartingParam systemServerStartingParam) {
        if (this.installed) {
            return;
        }
        safeLog(4, "SYSTEM_START v1.0.0: system-start callback received");
        long frameworkVersionCode = getFrameworkVersionCode();
        if (Process.myUid() != 1000
                || !GuardPolicy.expectedEnvironment(Build.DEVICE, Build.VERSION.SDK_INT, Build.VERSION.INCREMENTAL)
                || frameworkVersionCode < RegistryProtocol.MIN_FRAMEWORK_VERSION_CODE) {
            safeLog(5, "INACTIVE: environment check failed (uid=" + Process.myUid()
                    + ", device=" + Build.DEVICE
                    + ", sdk=" + Build.VERSION.SDK_INT
                    + ", incremental=" + Build.VERSION.INCREMENTAL
                    + ", vector=" + frameworkVersionCode + ")");
            return;
        }
        ArrayList arrayList = new ArrayList();
        try {
            String frameworkSha256 = AndroidFileAccess.frameworkSha256();
            RegistryProtocol.Environment environment = new RegistryProtocol.Environment(
                    Build.DEVICE, Build.VERSION.SDK_INT, Build.VERSION.INCREMENTAL, frameworkSha256);
            initializeEvents();
            ClassLoader classLoader = systemServerStartingParam.getClassLoader();
            Class<?> cls = Class.forName("miui.drm.ThemeReceiver", false, classLoader);
            Class<?> cls2 = Class.forName("miui.drm.ThemeReceiver$ValidateThemeTask", false, classLoader);
            Method declaredMethod = cls.getDeclaredMethod("validateTheme", Context.class, String.class, String.class, Map.class);
            Method declaredMethod2 = findValidateThemeBridge(cls);
            Method declaredMethod3 = cls2.getDeclaredMethod("doInBackground", Void[].class);
            Method declaredMethod4 = cls2.getDeclaredMethod("doInBackground", Object[].class);
            Method declaredMethod5 = cls2.getDeclaredMethod("onPostExecute", Void.class);
            Method declaredMethod6 = cls2.getDeclaredMethod("onPostExecute", Object.class);
            if (declaredMethod.getReturnType() != Void.TYPE || (declaredMethod2 != null && declaredMethod2.getReturnType() != Void.TYPE)) {
                throw new IllegalStateException("signature mismatch");
            }
            Method[] methodArr = {declaredMethod, declaredMethod2, declaredMethod3, declaredMethod4, declaredMethod5, declaredMethod6};
            for (Method method : methodArr) {
                if (method == null) {
                    continue;
                }
                method.setAccessible(true);
                if (!deoptimize(method)) {
                    safeLog(6, "INACTIVE: caller deoptimization failed");
                    return;
                }
            }
            arrayList.add(hook(declaredMethod3).setId("themekeep-cycle-start-v2").setExceptionMode(XposedInterface.ExceptionMode.PASSTHROUGH).intercept(new XposedInterface.Hooker() {
                public final Object intercept(XposedInterface.Chain chain) throws Throwable {
                    return ThemeKeepGuard.this.runValidationCycle(chain);
                }
            }));
            arrayList.add(hook(declaredMethod5).setId("themekeep-cycle-complete-v2").setExceptionMode(XposedInterface.ExceptionMode.PASSTHROUGH).intercept(new XposedInterface.Hooker() {
                public final Object intercept(XposedInterface.Chain chain) throws Throwable {
                    return ThemeKeepGuard.this.m2x4412cdd0(chain);
                }
            }));
            arrayList.add(hook(declaredMethod).setId("themekeep-exact-leaf-v2").setExceptionMode(XposedInterface.ExceptionMode.PASSTHROUGH).intercept(new XposedInterface.Hooker() {
                public final Object intercept(XposedInterface.Chain chain) throws Throwable {
                    return ThemeKeepGuard.this.m3xaaeb8d91(environment, chain);
                }
            }));
            this.installed = true;
            safeLog(4, "HOOK_READY v1.0.0: hash timeout clock=uptime; scope=system; device="
                    + environment.device + "; sdk=" + environment.sdk + "; vector=" + frameworkVersionCode);
            event("HOOK_READY", null, DiagnosticEvents.fields("scope", "system", "policy_changed", false, "hash_timeout_clock", "uptime"));
        } catch (Throwable th) {
            Iterator it = arrayList.iterator();
            while (it.hasNext()) {
                ((XposedInterface.HookHandle) it.next()).unhook();
            }
            safeLog(6, "INACTIVE: initialization failed (" + th.getClass().getSimpleName() + ")");
        }
    }

    Object runValidationCycle(XposedInterface.Chain chain) throws Throwable {
        Cycle cycle = new Cycle(Long.toString(this.sequence.incrementAndGet()));
        this.cycles.put(chain.getThisObject(), cycle);
        this.currentCycle.set(cycle);
        event("CYCLE_START", cycle, DiagnosticEvents.fields(new Object[0]));
        try {
            return chain.proceed();
        } catch (Throwable failure) {
            cycle.errors++;
            detail("WORKER_EXCEPTION", cycle, DiagnosticEvents.fields("exception", failure.getClass().getName()));
            throw failure;
        } finally {
            try {
                nativeFailures(cycle);
                finish(cycle, "CYCLE_FINISH");
            } finally {
                this.currentCycle.remove();
            }
        }
    }

    /* synthetic */ Object m2x4412cdd0(XposedInterface.Chain chain) throws Throwable {
        try {
            return chain.proceed();
        } finally {
            Cycle cycleRemove = this.cycles.remove(chain.getThisObject());
            if (cycleRemove != null) {
                finish(cycleRemove, "POST_EXECUTE");
            }
        }
    }

    /* synthetic */ Object m3xaaeb8d91(RegistryProtocol.Environment environment, XposedInterface.Chain chain) throws Throwable {
        GuardPolicy.Decision decision = GuardPolicy.Decision.IO_ERROR;
        Cycle cycle = this.currentCycle.get();
        String strPath = "<invalid-hook-arguments>";
        boolean z = false;
        try {
            if (chain.getArgs().size() == 4 && (chain.getArg(0) instanceof Context) && (chain.getArg(1) instanceof String) && (chain.getArg(2) instanceof String) && (chain.getArg(3) instanceof Map)) {
                // PackageManager resolves the UID for this validation's user.
                AndroidFileAccess androidFileAccess = new AndroidFileAccess((Context) chain.getArg(0));
                UniversalGuardPolicy universalGuardPolicy = new UniversalGuardPolicy(androidFileAccess, environment);
                if (cycle != null) {
                    cycle.invalid = (Map) chain.getArg(3);
                }
                strPath = DiagnosticEvents.path(chain.getArg(1));
                UniversalGuardPolicy.Result resultDecide = universalGuardPolicy.decide((String) chain.getArg(1), (String) chain.getArg(2));
                decision = resultDecide.decision;
                z = resultDecide.dynamic;
                Iterator<DiagnosticFault> it = resultDecide.faults.iterator();
                while (it.hasNext()) {
                    detail("FAULT", cycle, DiagnosticEvents.fields("decision", decision.name(), "fault", DiagnosticEvents.fault(it.next())));
                }
                if (resultDecide.registryProblem != null) {
                    if (cycle != null) {
                        cycle.errors++;
                    }
                    detail("REGISTRY_FALLBACK", cycle, DiagnosticEvents.fields("path", strPath, "decision", resultDecide.registryProblem.name()));
                }
            } else {
                detail("HOOK_ARGUMENTS", cycle, DiagnosticEvents.fields("path", "<invalid-hook-arguments>"));
            }
        } catch (Throwable th) {
            detail("GUARD_EXCEPTION", cycle, DiagnosticEvents.fields("path", "<invalid-hook-arguments>", "exception", th.getClass().getName()));
        }
        String str = strPath;
        if (decision == GuardPolicy.Decision.MATCH) {
            if (cycle != null) {
                cycle.matched++;
                if (z) {
                    cycle.dynamic++;
                }
            }
            long jIncrementAndGet = this.matched.incrementAndGet();
            if (jIncrementAndGet > 64) {
                return null;
            }
            StringBuilder sb = new StringBuilder("HASH_MATCH v1.0.0 source=");
            sb.append(z ? "registry" : "manual");
            sb.append(" matched_checks=");
            sb.append(jIncrementAndGet);
            safeLog(4, sb.toString());
            return null;
        }
        if (decision == GuardPolicy.Decision.INVALID_CONFIG || decision == GuardPolicy.Decision.IO_ERROR || decision == GuardPolicy.Decision.HASH_MISMATCH) {
            if (cycle != null) {
                cycle.errors++;
            }
            detail("CHECK", cycle, DiagnosticEvents.fields("path", str, "decision", decision.name(), "native_preserved", true));
        }
        try {
            Object objProceed = chain.proceed();
            nativeFailures(cycle);
            return objProceed;
        } catch (Throwable th2) {
            try {
                detail("NATIVE_EXCEPTION", cycle, DiagnosticEvents.fields("path", str, "exception", th2.getClass().getName()));
            } catch (Throwable unused) {
            }
            try {
                throw th2;
            } catch (Throwable th3) {
                nativeFailures(cycle);
                throw th3;
            }
        }
    }

    void initializeEvents() {
        final DiagnosticJournal journal = new DiagnosticJournal();
        this.events = new DiagnosticEvents(line -> {
            safeLog(4, "DIAG " + line);
            journal.append(line);
        }, new DiagnosticEvents.Clock() {
            @Override
            public long wall() {
                return System.currentTimeMillis();
            }

            @Override
            public long elapsed() {
                return SystemClock.elapsedRealtime();
            }

            @Override
            public long awake() {
                return SystemClock.uptimeMillis();
            }
        }, ProcessSession.bootId(), Process.myPid());
        event("BOOT", null, DiagnosticEvents.fields());
    }

    private void detail(String str, Cycle cycle, Map<String, Object> map) {
        if (cycle != null) {
            try {
                int i = cycle.details;
                cycle.details = i + 1;
                if (i >= 64) {
                    cycle.dropped++;
                    return;
                }
            } catch (Throwable unused) {
                return;
            }
        }
        event(str, cycle, map);
    }

    private void event(String str, Cycle cycle, Map<String, Object> map) {
        try {
            DiagnosticEvents diagnosticEvents = this.events;
            if (diagnosticEvents != null) {
                diagnosticEvents.emit(str, cycle == null ? null : cycle.id, map);
            }
        } catch (Throwable th) {
            try {
                safeLog(6, "JOURNAL_WRITE_FAILED event=" + str + " fault=" + DiagnosticEvents.json(DiagnosticEvents.fault(DiagnosticFault.capture("journal", "", th, 0, 0L))));
            } catch (Throwable unused) {
                safeLog(6, "JOURNAL_WRITE_FAILED details unavailable");
            }
        }
    }

    private void nativeFailures(Cycle cycle) {
        if (cycle == null || cycle.invalid == null) {
            return;
        }
        try {
            for (Map.Entry<?, ?> entry : cycle.invalid.entrySet()) {
                String strPath = DiagnosticEvents.path(entry.getKey());
                if (!cycle.nativeSeen.contains(strPath)) {
                    if (cycle.nativeSeen.size() >= 64) {
                        return;
                    }
                    cycle.nativeSeen.add(strPath);
                    event("NATIVE_FAILURE", cycle, DiagnosticEvents.fields("path", strPath, "reason", DiagnosticEvents.nativeReason(entry.getValue())));
                }
            }
        } catch (Throwable th) {
            detail("NATIVE_MAP_ERROR", cycle, DiagnosticEvents.fields("exception", th.getClass().getName()));
        }
    }

    private void finish(Cycle cycle, String str) {
        try {
            ArrayList arrayList = new ArrayList();
            if (cycle.invalid != null) {
                for (Map.Entry<?, ?> entry : cycle.invalid.entrySet()) {
                    if (arrayList.size() >= 8) {
                        break;
                    }
                    arrayList.add(DiagnosticEvents.fields("path", DiagnosticEvents.path(entry.getKey()), "reason", DiagnosticEvents.nativeReason(entry.getValue())));
                }
            }
            Long lValueOf = Long.valueOf(cycle.matched);
            Long lValueOf2 = Long.valueOf(cycle.dynamic);
            Long lValueOf3 = Long.valueOf(cycle.errors);
            Integer numValueOf = Integer.valueOf(cycle.invalid == null ? -1 : cycle.invalid.size());
            Integer numValueOf2 = Integer.valueOf(cycle.dropped);
            int iMax = cycle.invalid == null ? 0 : Math.max(0, cycle.invalid.size() - cycle.nativeSeen.size());
            event(str, cycle, DiagnosticEvents.fields("matched", lValueOf, "dynamic", lValueOf2, "errors", lValueOf3, "native_count", numValueOf, "native_failures_preview", arrayList, "dropped_details", numValueOf2, "native_paths_not_recorded", Integer.valueOf(iMax), "elapsed_duration_ms", Long.valueOf(SystemClock.elapsedRealtime() - cycle.started), "awake_duration_ms", Long.valueOf(SystemClock.uptimeMillis() - cycle.awakeStarted)));
        } catch (Throwable th) {
            safeLog(6, "DIAGNOSTIC_SUMMARY_FAILED " + th.getClass().getName());
        }
    }

    private static Method findValidateThemeBridge(Class<?> themeReceiverCls) {
        try {
            return themeReceiverCls.getDeclaredMethod("-$$Nest$mvalidateTheme", themeReceiverCls, Context.class, String.class, String.class, Map.class);
        } catch (NoSuchMethodException ignored) {
            for (Method method : themeReceiverCls.getDeclaredMethods()) {
                if (method.isSynthetic()
                        && Modifier.isStatic(method.getModifiers())
                        && method.getReturnType() == Void.TYPE) {
                    Class<?>[] params = method.getParameterTypes();
                    if (params.length == 5
                            && params[0] == themeReceiverCls
                            && params[1] == Context.class
                            && params[2] == String.class
                            && params[3] == String.class
                            && params[4] == Map.class) {
                        return method;
                    }
                }
            }
            return null;
        }
    }

    private void safeLog(int i, String str) {
        try {
            if (str.startsWith("HOOK_READY") || str.startsWith("INACTIVE") || str.startsWith("SYSTEM_START")) {
                str += ProcessSession.logSuffix();
            }
            log(i, null, str);
        } catch (Throwable unused) {
        }
    }
}
