package dev.themekeep.bridge;

import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.os.Looper;
import android.os.Process;
import android.system.StructStat;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.concurrent.atomic.AtomicBoolean;
import dev.themekeep.shared.ProcessSession;
import dev.themekeep.shared.RegistryProtocol;
import dev.themekeep.shared.ThemeSystemIdentity;

/** Hooks Theme Manager local DRM rights checks and publishes verified files to the guard registry. */
public final class ThemeStoreBridge extends XposedModule {
    private final AtomicBoolean checking = new AtomicBoolean();
    private boolean installed;

    private void note(int level, String message) {
        try {
            if (message.startsWith("HOOK_READY") || message.startsWith("INACTIVE") || message.startsWith("PACKAGE_READY")) {
                message += ProcessSession.logSuffix();
            }
            log(level, null, ThemeSystemIdentity.BRIDGE_LOG_PREFIX + message);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onPackageReady(XposedModuleInterface.PackageReadyParam packageReadyParam) {
        if (this.installed || !ThemeSystemIdentity.THEME_MANAGER_PACKAGE.equals(packageReadyParam.getPackageName())) {
            return;
        }
        note(4, "PACKAGE_READY v1.0.0");
        try {
            long frameworkVersionCode = getFrameworkVersionCode();
            ApplicationInfo appInfo = packageReadyParam.getApplicationInfo();
            int writerUid = Process.myUid();
            if (writerUid > 0
                    && appInfo != null
                    && appInfo.uid == writerUid
                    && RegistryProtocol.validEnvironment(Build.DEVICE, Build.VERSION.SDK_INT, Build.VERSION.INCREMENTAL)
                    && frameworkVersionCode >= RegistryProtocol.MIN_FRAMEWORK_VERSION_CODE
                    && ThemeSystemIdentity.isTrustedThemeManagerApk(appInfo)) {
                String frameworkSha256 = ThemeSystemIdentity.frameworkSha256(RegistryProtocol.MAX_FILE_BYTES);
                RegistryProtocol.Environment environment = new RegistryProtocol.Environment(
                        Build.DEVICE, Build.VERSION.SDK_INT, Build.VERSION.INCREMENTAL, frameworkSha256);
                ClassLoader classLoader = packageReadyParam.getClassLoader();
                Class<?> rightsHelperCls = Class.forName("com.android.thememanager.module.detail.util.ResourceRightsHelper", false, classLoader);
                Class<?> resourceCls = Class.forName("com.android.thememanager.basemodule.resource.model.Resource", false, classLoader);
                Class<?> contextCls = Class.forName("com.android.thememanager.ResourceContext", false, classLoader);
                Class<?> controllerCls = Class.forName("com.android.thememanager.controller.ThemeController", false, classLoader);
                Class<?> drmServiceCls = Class.forName("com.android.thememanager.controller.online.DrmService", false, classLoader);
                Class<?> drmResultCls = Class.forName("miui.drm.DrmManager$DrmResult", false, classLoader);
                Method checkMethod = rightsHelperCls.getDeclaredMethod("k", contextCls, controllerCls, drmServiceCls, resourceCls);
                if (!Modifier.isStatic(checkMethod.getModifiers()) || checkMethod.getReturnType() != drmResultCls) {
                    throw new IllegalStateException("signature mismatch on ResourceRightsHelper.k");
                }
                final Object drmSuccess = drmResultCls.getField("DRM_SUCCESS").get(null);
                Class<?> taskCls = Class.forName("com.android.thememanager.module.detail.util.ResourceRightsHelper$CheckRightsTask", false, classLoader);
                Executable[] deoptimizeTargets = {
                    checkMethod,
                    taskCls.getDeclaredMethod("k", Void[].class),
                    taskCls.getDeclaredMethod("doInBackground", Object[].class)
                };
                for (Executable target : deoptimizeTargets) {
                    if (!deoptimize(target)) {
                        throw new IllegalStateException("deoptimize failed: " + target.getName());
                    }
                }
                final ResourceReader resourceReader = new ResourceReader(classLoader);
                final RegistryPublisher registryPublisher = new RegistryPublisher(environment, writerUid);
                final int activeUid = writerUid;
                hook(checkMethod)
                        .setId("themekeep-bridge-register-v1.0.0")
                        .setExceptionMode(XposedInterface.ExceptionMode.PASSTHROUGH)
                        .intercept(new XposedInterface.Hooker() {
                            @Override
                            public final Object intercept(XposedInterface.Chain chain) throws Throwable {
                                return ThemeStoreBridge.this.onRightsCheck(resourceReader, registryPublisher, activeUid, drmSuccess, chain);
                            }
                        });
                this.installed = true;
                note(4, "HOOK_READY v1.0.0 dynamic-local-resource registration writer_uid="
                        + writerUid
                        + " device=" + environment.device
                        + " sdk=" + environment.sdk
                        + " vector=" + frameworkVersionCode);
                return;
            }
            note(5, "INACTIVE environment/artifact gate (uid=" + writerUid
                    + ", appUid=" + (appInfo == null ? -1 : appInfo.uid)
                    + ", device=" + Build.DEVICE
                    + ", sdk=" + Build.VERSION.SDK_INT
                    + ", incremental=" + Build.VERSION.INCREMENTAL
                    + ", vector=" + frameworkVersionCode
                    + ", sourceDir=" + (appInfo == null ? "null" : appInfo.sourceDir) + ")");
        } catch (Throwable th) {
            note(6, "INACTIVE initialization " + th.getClass().getSimpleName() + ": " + th.getMessage());
        }
    }

    private Object onRightsCheck(
            ResourceReader resourceReader,
            RegistryPublisher registryPublisher,
            int writerUid,
            Object drmSuccess,
            XposedInterface.Chain chain) throws Throwable {
        StructStat control;
        try {
            control = registryPublisher.enabledControl();
        } catch (Exception ignored) {
            control = null;
        }
        if (control == null) {
            return chain.proceed();
        }
        boolean registered = false;
        try {
            if (chain.getArgs().size() == 4) {
                BridgePolicy.Candidate candidate = resourceReader.read(chain.getArg(0), chain.getArg(3));
                if (BridgePolicy.matches(candidate)) {
                    if (Looper.myLooper() == Looper.getMainLooper()) {
                        note(5, "ORIGINAL main-thread validation refused");
                    } else if (this.checking.compareAndSet(false, true)) {
                        try {
                            note(4, "VERIFY_BEGIN v1.0.0 source_leaves=" + candidate.components.size() + " bundle=" + candidate.bundle());
                            StableFiles.Verified verified = new StableFiles().verify(candidate, writerUid);
                            if (!BridgePolicy.same(candidate, resourceReader.read(chain.getArg(0), chain.getArg(3)))) {
                                throw new IllegalStateException("resource changed");
                            }
                            int publishedCount = registryPublisher.publish(verified, control);
                            boolean stillValid = verified.stillStable()
                                    && BridgePolicy.same(candidate, resourceReader.read(chain.getArg(0), chain.getArg(3)))
                                    && StableFiles.same(control, registryPublisher.enabledControl());
                            if (stillValid) {
                                note(4, "REGISTERED v1.0.0 source_leaves=" + candidate.components.size() + " protected_candidates=" + publishedCount);
                            } else {
                                note(5, "ORIGINAL source/metadata changed after publication");
                            }
                            registered = stillValid;
                        } catch (Throwable th) {
                            registered = false;
                            note(5, "ORIGINAL guard exception " + th.getClass().getSimpleName() + ": " + th.getMessage());
                        } finally {
                            this.checking.set(false);
                        }
                    }
                } else if (candidate == null || !candidate.f0local) {
                    Object codeObj = ResourceReader.callNoArg(chain.getArg(0), "getResourceCode");
                    String code = ((codeObj instanceof String) && BridgePolicy.validCode((String) codeObj)) ? (String) codeObj : "invalid";
                    note(5, "ORIGINAL candidate=" + (candidate == null ? "null" : "unclean") + " resourceCode=" + code);
                } else {
                    note(5, "ORIGINAL unsupported local resource shape");
                }
            }
        } catch (Throwable th) {
            registered = false;
            note(5, "ORIGINAL guard exception " + th.getClass().getSimpleName() + ": " + th.getMessage());
        }
        return registered ? drmSuccess : chain.proceed();
    }
}
