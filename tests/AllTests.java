import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.os.Process;
import android.system.Os;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import dev.themekeep.app.GuardStoreManager;
import dev.themekeep.bridge.BridgeManifest;
import dev.themekeep.bridge.BridgePolicy;
import dev.themekeep.bridge.RegistryPublisher;
import dev.themekeep.bridge.StableFiles;
import dev.themekeep.bridge.ThemeStoreBridge;
import dev.themekeep.guard.AndroidFileAccess;
import dev.themekeep.guard.GuardPolicy;
import dev.themekeep.guard.ThemeKeepGuard;
import dev.themekeep.guard.UniversalGuardPolicy;
import dev.themekeep.shared.RegistryProtocol;
import dev.themekeep.shared.ThemeSystemIdentity;

public final class AllTests {
    private static int passed = 0;

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("FAILED: " + msg);
        }
        passed++;
    }

    private static String sha256Hex(byte[] data) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
        char[] hex = "0123456789abcdef".toCharArray();
        char[] out = new char[64];
        for (int i = 0; i < 32; i++) {
            int b = digest[i] & 0xff;
            out[i * 2] = hex[b >>> 4];
            out[i * 2 + 1] = hex[b & 0x0f];
        }
        return new String(out);
    }

    private static String allowlistJson(String device, int sdk, String inc, String fwSha, boolean enabled, String path, long size, String fileSha) {
        String comp = path == null
                ? "[]"
                : "[{\"path\":\"" + path + "\",\"size\":" + size + ",\"sha256\":\"" + fileSha + "\"}]";
        return "{\"schema\":1,\"enabled\":" + enabled
                + ",\"device\":\"" + device + "\""
                + ",\"sdk\":" + sdk
                + ",\"incremental\":\"" + inc + "\""
                + ",\"framework_sha256\":\"" + fwSha + "\""
                + ",\"components\":" + comp + "}";
    }

    private static Context contextWithThemeManager(int uid, String sourceDir, int flags) {
        Context ctx = new Context();
        ApplicationInfo info = new ApplicationInfo();
        info.packageName = ThemeSystemIdentity.THEME_MANAGER_PACKAGE;
        info.uid = uid;
        info.sourceDir = sourceDir;
        info.flags = flags;
        ctx.pm.putPackage(ThemeSystemIdentity.THEME_MANAGER_PACKAGE, info);
        return ctx;
    }

    private static void testRegistryProtocol() throws Exception {
        String fwA = sha256Hex("framework-v1".getBytes(StandardCharsets.UTF_8));
        String fwB = sha256Hex("framework-v2".getBytes(StandardCharsets.UTF_8));
        RegistryProtocol.Environment envA = new RegistryProtocol.Environment("houji", 35, "OS2.0.10.0.VNBCNXM", fwA);
        RegistryProtocol.Environment envB = new RegistryProtocol.Environment("houji", 36, "OS3.0.1.0.WNBCNXM", fwB);

        byte[] themeBytes = "theme-bytes".getBytes(StandardCharsets.UTF_8);
        String themeSha = sha256Hex(themeBytes);
        String gen = UUID.randomUUID().toString();
        RegistryProtocol.Entry entry = new RegistryProtocol.Entry("/data/system/theme/icons", themeBytes.length, themeSha);
        RegistryProtocol.Document doc = new RegistryProtocol.Document(true, gen, Collections.singletonList(entry));

        // Works with legacy 6101 and arbitrary dynamic UID 10234
        String json = RegistryProtocol.serialize(doc, envA, 10234);
        RegistryProtocol.Document parsed = RegistryProtocol.parse(json, envA, 10234);
        check(parsed.enabled, "RegistryProtocol round-trip enabled");
        check(parsed.entries.size() == 1 && parsed.entries.get(0).sha256.equals(themeSha), "RegistryProtocol round-trip entry");

        // Mismatched writer_uid rejected cleanly
        boolean writerMismatch = false;
        try {
            RegistryProtocol.parse(json, envA, 6101);
        } catch (IllegalArgumentException e) {
            writerMismatch = true;
        }
        check(writerMismatch, "RegistryProtocol rejects mismatched writer_uid");

        // Invalid writer_uid <= 0 rejected
        boolean badWriterUid = false;
        try {
            RegistryProtocol.serialize(doc, envA, 0);
        } catch (IllegalArgumentException e) {
            badWriterUid = true;
        }
        check(badWriterUid, "RegistryProtocol rejects writer_uid <= 0");

        // Mismatch across OS/framework update throws EnvironmentMismatchException with enabled & entries
        boolean threwMismatch = false;
        try {
            RegistryProtocol.parse(json, envB, 10234);
        } catch (RegistryProtocol.EnvironmentMismatchException e) {
            threwMismatch = true;
            check(e.enabled && e.entries.size() == 1, "EnvironmentMismatchException carries enabled and entries");
        }
        check(threwMismatch, "EnvironmentMismatchException thrown when env changes");

        // Disabled document across env mismatch keeps enabled=false
        String disabledJson = RegistryProtocol.serialize(
                new RegistryProtocol.Document(false, UUID.randomUUID().toString(), Collections.emptyList()), envA, 6101);
        boolean threwDisabledMismatch = false;
        try {
            RegistryProtocol.parse(disabledJson, envB, 6101);
        } catch (RegistryProtocol.EnvironmentMismatchException e) {
            threwDisabledMismatch = true;
            check(!e.enabled, "EnvironmentMismatchException preserves enabled=false");
        }
        check(threwDisabledMismatch, "EnvironmentMismatchException preserves disabled flag");

        boolean badEnv = false;
        try {
            new RegistryProtocol.Environment("", 35, "OS2", fwA);
        } catch (IllegalArgumentException e) {
            badEnv = true;
        }
        check(badEnv, "Empty device rejected");
        boolean badSdk = false;
        try {
            new RegistryProtocol.Environment("houji", 0, "OS2", fwA);
        } catch (IllegalArgumentException e) {
            badSdk = true;
        }
        check(badSdk, "Non-positive SDK rejected");
        boolean badSha = false;
        try {
            new RegistryProtocol.Environment("houji", 35, "OS2", "ABCD");
        } catch (IllegalArgumentException e) {
            badSha = true;
        }
        check(badSha, "Invalid framework sha256 rejected");
    }

    private static void testThemeSystemIdentityAndDynamicUid(Path sandbox) throws Exception {
        Os.reset(sandbox);
        Os.putFile("/product/priv-app/MIUIThemeManager/MIUIThemeManager.apk", "stock".getBytes(StandardCharsets.UTF_8), 0, 0, 0644);
        Os.putFile("/data/app/updated/com.android.thememanager/base.apk", "updated-sys".getBytes(StandardCharsets.UTF_8), 1000, 1000, 0644);
        Os.putFile("/data/app/evil/base.apk", "evil".getBytes(StandardCharsets.UTF_8), 10200, 10200, 0644);

        Context stockCtx = contextWithThemeManager(10234, "/product/priv-app/MIUIThemeManager/MIUIThemeManager.apk", ApplicationInfo.FLAG_SYSTEM);
        check(ThemeSystemIdentity.resolveThemeManagerUid(stockCtx, true) == 10234,
                "ThemeSystemIdentity resolves dynamic non-6101 stock ThemeManager UID");

        Context updatedCtx = contextWithThemeManager(6101, "/data/app/updated/com.android.thememanager/base.apk",
                ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP);
        check(ThemeSystemIdentity.resolveThemeManagerUid(updatedCtx, true) == 6101,
                "ThemeSystemIdentity accepts FLAG_UPDATED_SYSTEM_APP under /data/app with uid 1000");

        Context spoofedCtx = contextWithThemeManager(10234, "/data/app/evil/base.apk", 0);
        boolean rejectedUserApp = false;
        try {
            ThemeSystemIdentity.resolveThemeManagerUid(spoofedCtx, true);
        } catch (Exception e) {
            rejectedUserApp = true;
        }
        check(rejectedUserApp, "ThemeSystemIdentity rejects user app without FLAG_SYSTEM");
    }

    private static void testGuardPolicy() throws Exception {
        check(GuardPolicy.expectedEnvironment("aurora", 36, "OS3.0.2.0"), "GuardPolicy accepts arbitrary valid env");
        check(!GuardPolicy.expectedEnvironment("", 36, "OS3.0.2.0"), "GuardPolicy rejects empty device");
        check(!GuardPolicy.expectedEnvironment("aurora", 0, "OS3.0.2.0"), "GuardPolicy rejects sdk<=0");
        check(!GuardPolicy.expectedEnvironment("aurora", 36, null), "GuardPolicy rejects null incremental");

        String filePath = "/data/system/theme/icons";
        String fileSha = sha256Hex("icon-pack".getBytes(StandardCharsets.UTF_8));
        String legacyCfg = allowlistJson("songyuan", 37, "OS4.0.4.0.XGNCNXM",
                "1d9a5ba9d8fd9ddbbc60ef3d042bfd8475665b9d0cc3ca262c425ab30e5a24c5",
                true, filePath, 9, fileSha);
        GuardPolicy legacyPolicy = new GuardPolicy(new GuardPolicy.FileAccess() {
            @Override public String readTrustedConfig() { return legacyCfg; }
            @Override public String stableSha256(String p, long s) { return fileSha; }
        });
        check(legacyPolicy.decide(filePath, GuardPolicy.RIGHTS_ROOT) == GuardPolicy.Decision.MATCH,
                "GuardPolicy accepts legacy allowlist.json");

        String newFw = sha256Hex("new-fw".getBytes(StandardCharsets.UTF_8));
        String newCfg = allowlistJson("xiaomi15", 35, "OS2.0.100.0.VOCCNXM", newFw, true, filePath, 9, fileSha);
        GuardPolicy newPolicy = new GuardPolicy(new GuardPolicy.FileAccess() {
            @Override public String readTrustedConfig() { return newCfg; }
            @Override public String stableSha256(String p, long s) { return fileSha; }
        });
        check(newPolicy.decide(filePath, GuardPolicy.RIGHTS_ROOT) == GuardPolicy.Decision.MATCH,
                "GuardPolicy accepts updated ROM allowlist.json");

        String badHashCfg = allowlistJson("xiaomi15", 35, "OS2.0.100.0", "not-a-sha256", true, filePath, 9, fileSha);
        GuardPolicy badPolicy = new GuardPolicy(new GuardPolicy.FileAccess() {
            @Override public String readTrustedConfig() { return badHashCfg; }
            @Override public String stableSha256(String p, long s) { return fileSha; }
        });
        check(badPolicy.decide(filePath, GuardPolicy.RIGHTS_ROOT) == GuardPolicy.Decision.INVALID_CONFIG,
                "GuardPolicy rejects malformed framework_sha256 in allowlist.json");
    }

    private static void testUniversalGuardPolicyAndAndroidFileAccess(Path sandbox) throws Exception {
        Os.reset(sandbox);
        byte[] fw1 = "miui-framework-rom1".getBytes(StandardCharsets.UTF_8);
        String fw1Sha = sha256Hex(fw1);
        Os.putFile("/system_ext/framework/miui-framework.jar", fw1, 0, 0, 0644);
        check(fw1Sha.equals(AndroidFileAccess.frameworkSha256()), "AndroidFileAccess reads /system_ext/framework/miui-framework.jar");
        check(fw1Sha.equals(ThemeSystemIdentity.frameworkSha256(RegistryProtocol.MAX_FILE_BYTES)),
                "ThemeSystemIdentity reads /system_ext/framework/miui-framework.jar");

        Os.reset(sandbox);
        byte[] fw2 = "miui-framework-system".getBytes(StandardCharsets.UTF_8);
        String fw2Sha = sha256Hex(fw2);
        Os.putFile("/system/framework/miui-framework.jar", fw2, 0, 0, 0644);
        check(fw2Sha.equals(AndroidFileAccess.frameworkSha256()), "AndroidFileAccess falls back to /system/framework/miui-framework.jar");

        // Test AndroidFileAccess dynamic writer UID check against PackageManager
        int dynamicUid = 10288;
        Os.putFile("/product/app/MIUIThemeManager/MIUIThemeManager.apk", "stock".getBytes(StandardCharsets.UTF_8), 0, 0, 0644);
        Os.putDir(ThemeSystemIdentity.CONFIG_DIR, 0, 1000, 0755);
        Os.putDir(ThemeSystemIdentity.REGISTRY_DIR, dynamicUid, dynamicUid, 0755);

        RegistryProtocol.Environment env = new RegistryProtocol.Environment("aurora", 36, "OS3.0.1.0", fw2Sha);
        String regJson = RegistryProtocol.serialize(
                new RegistryProtocol.Document(true, UUID.randomUUID().toString(),
                        Collections.singletonList(new RegistryProtocol.Entry("/data/system/theme/icons", 4, sha256Hex("icon".getBytes(StandardCharsets.UTF_8))))),
                env, dynamicUid);
        Os.putFile(ThemeSystemIdentity.REGISTRY_PATH, regJson.getBytes(StandardCharsets.UTF_8), dynamicUid, dynamicUid, 0644);

        AndroidFileAccess afa = new AndroidFileAccess(contextWithThemeManager(dynamicUid, "/product/app/MIUIThemeManager/MIUIThemeManager.apk", ApplicationInfo.FLAG_SYSTEM));
        check(afa.expectedWriterUid() == dynamicUid, "AndroidFileAccess resolves expectedWriterUid dynamically");
        UniversalGuardPolicy.Snapshot snap = afa.readRegistry();
        check(snap != null && snap.raw.equals(regJson), "AndroidFileAccess reads registry owned by dynamic UID 10288");

        int profileUid = 1000000 + dynamicUid;
        String profileDir = ThemeSystemIdentity.CONFIG_DIR + "/registrations-10";
        String profileJson = RegistryProtocol.serialize(
                new RegistryProtocol.Document(true, UUID.randomUUID().toString(), Collections.emptyList()),
                env, profileUid);
        Os.putDir(profileDir, profileUid, profileUid, 0755);
        Os.putFile(profileDir + "/registry.json", profileJson.getBytes(StandardCharsets.UTF_8), profileUid, profileUid, 0644);
        AndroidFileAccess profileAccess = new AndroidFileAccess(contextWithThemeManager(profileUid, "/product/app/MIUIThemeManager/MIUIThemeManager.apk", ApplicationInfo.FLAG_SYSTEM));
        check(profileJson.equals(profileAccess.readRegistry().raw), "Secondary user reads their own registry");
        check(regJson.equals(afa.readRegistry().raw), "Primary user's registry stays accessible");

        // Spoofed file owned by 6101 when live ThemeManager is 10288 must be rejected!
        Os.putFile(ThemeSystemIdentity.REGISTRY_PATH, regJson.getBytes(StandardCharsets.UTF_8), 6101, 6101, 0644);
        boolean rejectedMismatchOwner = false;
        try {
            afa.readRegistry();
        } catch (AndroidFileAccess.AccessException e) {
            rejectedMismatchOwner = true;
        }
        check(rejectedMismatchOwner, "AndroidFileAccess rejects registry file not owned by resolved live ThemeManager UID");

        // Test empty components in allowlist.json + dynamic registry match in UniversalGuardPolicy
        String allowEmpty = allowlistJson("aurora", 36, "OS3.0.1.0", fw2Sha, true, null, 0, null);
        String iconSha = sha256Hex("icon".getBytes(StandardCharsets.UTF_8));
        RegistryProtocol.Environment oldEnv = new RegistryProtocol.Environment("aurora", 35, "OS2.0.1.0", fw1Sha);
        String staleRegJson = RegistryProtocol.serialize(
                new RegistryProtocol.Document(true, UUID.randomUUID().toString(),
                        Collections.singletonList(new RegistryProtocol.Entry("/data/system/theme/icons", 4, iconSha))),
                oldEnv, dynamicUid);

        UniversalGuardPolicy stalePolicy = new UniversalGuardPolicy(new UniversalGuardPolicy.Files() {
            @Override public int expectedWriterUid() { return dynamicUid; }
            @Override public String readTrustedConfig() { return allowEmpty; }
            @Override public String stableSha256(String p, long s) { return iconSha; }
            @Override public UniversalGuardPolicy.Snapshot readRegistry() { return new UniversalGuardPolicy.Snapshot(staleRegJson, "id1"); }
            @Override public UniversalGuardPolicy.Digest stableDigest(String p, List<Long> sizes) { return new UniversalGuardPolicy.Digest(4, iconSha); }
        }, env);
        UniversalGuardPolicy.Result staleRes = stalePolicy.decide("/data/system/theme/icons", GuardPolicy.RIGHTS_ROOT);
        check(staleRes.decision == GuardPolicy.Decision.INVALID_CONFIG && !staleRes.dynamic && !staleRes.faults.isEmpty(),
                "UniversalGuardPolicy rejects stale-env dynamic registry cleanly when allowlist has empty components");

        String allowFallback = allowlistJson("aurora", 36, "OS3.0.1.0", fw2Sha, true, "/data/system/theme/icons", 4, iconSha);
        UniversalGuardPolicy fallbackStaticPolicy = new UniversalGuardPolicy(new UniversalGuardPolicy.Files() {
            @Override public int expectedWriterUid() { return dynamicUid; }
            @Override public String readTrustedConfig() { return allowFallback; }
            @Override public String stableSha256(String p, long s) { return iconSha; }
            @Override public UniversalGuardPolicy.Snapshot readRegistry() { return new UniversalGuardPolicy.Snapshot(staleRegJson, "id1"); }
            @Override public UniversalGuardPolicy.Digest stableDigest(String p, List<Long> sizes) { return new UniversalGuardPolicy.Digest(4, iconSha); }
        }, env);
        UniversalGuardPolicy.Result fallbackRes = fallbackStaticPolicy.decide("/data/system/theme/icons", GuardPolicy.RIGHTS_ROOT);
        check(fallbackRes.decision == GuardPolicy.Decision.MATCH && !fallbackRes.dynamic
                && fallbackRes.registryProblem == GuardPolicy.Decision.INVALID_CONFIG,
                "UniversalGuardPolicy falls back to static allowlist with registryProblem=INVALID_CONFIG");

        UniversalGuardPolicy matchingPolicy = new UniversalGuardPolicy(new UniversalGuardPolicy.Files() {
            @Override public int expectedWriterUid() { return dynamicUid; }
            @Override public String readTrustedConfig() { return allowEmpty; }
            @Override public String stableSha256(String p, long s) { return iconSha; }
            @Override public UniversalGuardPolicy.Snapshot readRegistry() { return new UniversalGuardPolicy.Snapshot(regJson, "id2"); }
            @Override public UniversalGuardPolicy.Digest stableDigest(String p, List<Long> sizes) { return new UniversalGuardPolicy.Digest(4, iconSha); }
        }, env);
        UniversalGuardPolicy.Result dynRes = matchingPolicy.decide("/data/system/theme/icons", GuardPolicy.RIGHTS_ROOT);
        check(dynRes.decision == GuardPolicy.Decision.MATCH && dynRes.dynamic,
                "UniversalGuardPolicy matches dynamic registry entry even when allowlist components=[]");
    }

    private static void testRegistryPublisherDynamicUid(Path sandbox) throws Exception {
        Os.reset(sandbox);
        int writerUid = 10311;
        Process.uid = writerUid;
        Os.currentUid = writerUid;
        Os.currentEuid = writerUid;
        Os.putDir(ThemeSystemIdentity.CONFIG_DIR, 0, 1000, 0755);
        Os.putDir(ThemeSystemIdentity.REGISTRY_DIR, writerUid, writerUid, 0755);
        Os.putFile(dev.themekeep.shared.StoreControlMode.LOCK_PATH, new byte[0], 0, 1000, 0644);

        String fwOld = sha256Hex("fw-old".getBytes(StandardCharsets.UTF_8));
        String fwNew = sha256Hex("fw-new".getBytes(StandardCharsets.UTF_8));
        RegistryProtocol.Environment envOld = new RegistryProtocol.Environment("houji", 35, "OS2.0.1.0", fwOld);
        RegistryProtocol.Environment envNew = new RegistryProtocol.Environment("houji", 36, "OS3.0.2.0", fwNew);
        Os.putFile(ThemeSystemIdentity.CONFIG_PATH,
                allowlistJson("houji", 36, "OS3.0.2.0", fwNew, true, null, 0, null).getBytes(StandardCharsets.UTF_8),
                0, 1000, dev.themekeep.shared.StoreControlMode.ENABLED);

        String existingComponentPath = "/data/system/theme/clock_2x4";
        byte[] existingData = "clock-data".getBytes(StandardCharsets.UTF_8);
        String existingSha = sha256Hex(existingData);
        Os.putFile(existingComponentPath, existingData, writerUid, writerUid, 0644);

        String preOtaRegistry = RegistryProtocol.serialize(
                new RegistryProtocol.Document(true, UUID.randomUUID().toString(),
                        Collections.singletonList(new RegistryProtocol.Entry(existingComponentPath, existingData.length, existingSha))),
                envOld, writerUid);
        Os.putFile(ThemeSystemIdentity.REGISTRY_PATH,
                preOtaRegistry.getBytes(StandardCharsets.UTF_8), writerUid, writerUid, 0644);

        String id = UUID.randomUUID().toString();
        String rootPath = BridgeManifest.contentRoot(0) + "icons/" + id + ".mrc";
        byte[] iconsData = "new-icons-after-ota".getBytes(StandardCharsets.UTF_8);
        Os.putFile(rootPath, iconsData, writerUid, writerUid, 0644);
        BridgePolicy.Component comp = new BridgePolicy.Component("icons", id, rootPath, "/data/system/theme/icons");
        BridgePolicy.Candidate cand = new BridgePolicy.Candidate(id, "", "icons", rootPath, "", true, Collections.singletonList(comp));
        StableFiles.Verified verified = new StableFiles().verify(cand, writerUid);

        RegistryPublisher publisher = new RegistryPublisher(envNew, writerUid);
        int publishedCount = publisher.publish(verified);
        check(publishedCount == 2, "RegistryPublisher works with dynamic writer UID 10311 (count=" + publishedCount + ")");

        byte[] updatedBytes = Files.readAllBytes(Os.toRealPath(ThemeSystemIdentity.REGISTRY_PATH));
        RegistryProtocol.Document rebuiltDoc = RegistryProtocol.parse(new String(updatedBytes, StandardCharsets.UTF_8), envNew, writerUid);
        check(rebuiltDoc.entries.size() == 2, "Rebuilt registry parses under dynamic UID and new Environment");

        // Disabled old-env registry must remain disabled
        String disabledOld = RegistryProtocol.serialize(
                new RegistryProtocol.Document(false, UUID.randomUUID().toString(), Collections.emptyList()), envOld, writerUid);
        Os.putFile(ThemeSystemIdentity.REGISTRY_PATH,
                disabledOld.getBytes(StandardCharsets.UTF_8), writerUid, writerUid, 0644);
        boolean refusedDisabled = false;
        try {
            publisher.publish(verified);
        } catch (Exception e) {
            refusedDisabled = e.getMessage() != null && e.getMessage().contains("registry disabled");
        }
        check(refusedDisabled, "RegistryPublisher refuses rebuild when pre-OTA registry had enabled=false");
    }

    private static void testStartupGates(Path sandbox) throws Exception {
        Os.reset(sandbox);
        byte[] fw = "universal-framework".getBytes(StandardCharsets.UTF_8);
        Os.putFile("/system_ext/framework/miui-framework.jar", fw, 0, 0, 0644);
        Os.putFile("/product/app/MIUIThemeManager/MIUIThemeManager.apk", "any-version-apk".getBytes(StandardCharsets.UTF_8), 0, 0, 0644);
        Os.putFile("/data/app/sys-update/base.apk", "updated-apk".getBytes(StandardCharsets.UTF_8), 1000, 1000, 0644);

        Process.uid = 1000;
        Build.DEVICE = "dali";
        Build.VERSION.SDK_INT = 36;
        Build.VERSION.INCREMENTAL = "OS3.0.9.0.WMLCNXM";

        XposedModule.frameworkVersionCode = 3113L;
        ThemeKeepGuard guardTooOldVector = new ThemeKeepGuard();
        guardTooOldVector.onSystemServerStarting(new XposedModuleInterface.SystemServerStartingParam() {
            @Override public ClassLoader getClassLoader() { return AllTests.class.getClassLoader(); }
        });
        check(guardTooOldVector.logs.stream().anyMatch(s -> s.contains("INACTIVE")),
                "ThemeKeepGuard rejects Vector version < 3114");

        XposedModule.frameworkVersionCode = 3120L;
        ThemeKeepGuard guardOk = new ThemeKeepGuard();
        guardOk.onSystemServerStarting(new XposedModuleInterface.SystemServerStartingParam() {
            @Override public ClassLoader getClassLoader() { return AllTests.class.getClassLoader(); }
        });
        check(guardOk.logs.stream().noneMatch(s -> s.contains("environment check failed")),
                "ThemeKeepGuard passes env/vector>=3114/frameworkSha256 gates");
        check(guardOk.logs.stream().anyMatch(s -> s.contains("HOOK_READY v1.0.0") && s.contains("device=dali") && s.contains("sdk=36") && s.contains("vector=3120")),
                "ThemeKeepGuard activates HOOK_READY v1.0.0 even without compiler-specific -$$Nest$mvalidateTheme");

        // ThemeStoreBridge accepts dynamic UID 10255 and updated system APK
        Process.uid = 10255;
        ApplicationInfo updatedSysApp = new ApplicationInfo();
        updatedSysApp.packageName = "com.android.thememanager";
        updatedSysApp.uid = 10255;
        updatedSysApp.flags = ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP;
        updatedSysApp.sourceDir = "/data/app/sys-update/base.apk";
        XposedModuleInterface.PackageReadyParam readyParam = new XposedModuleInterface.PackageReadyParam() {
            @Override public String getPackageName() { return "com.android.thememanager"; }
            @Override public ApplicationInfo getApplicationInfo() { return updatedSysApp; }
            @Override public ClassLoader getClassLoader() { return AllTests.class.getClassLoader(); }
        };

        XposedModule.frameworkVersionCode = 3113L;
        ThemeStoreBridge bridgeTooOldVector = new ThemeStoreBridge();
        bridgeTooOldVector.onPackageReady(readyParam);
        check(bridgeTooOldVector.logs.stream().anyMatch(s -> s.contains("INACTIVE")),
                "ThemeStoreBridge rejects Vector version < 3114");

        XposedModule.frameworkVersionCode = 3120L;
        ThemeStoreBridge bridgeOk = new ThemeStoreBridge();
        bridgeOk.onPackageReady(readyParam);
        check(bridgeOk.logs.stream().anyMatch(s -> s.contains("HOOK_READY v1.0.0") && s.contains("writer_uid=10255") && s.contains("vector=3120")),
                "ThemeStoreBridge activates on dynamic UID 10255 and updated system APK at Vector 3120");

        // Rejects non-system user APK
        ApplicationInfo spoofApp = new ApplicationInfo();
        spoofApp.packageName = "com.android.thememanager";
        spoofApp.uid = 10255;
        spoofApp.flags = 0;
        spoofApp.sourceDir = "/data/app/sys-update/base.apk";
        ThemeStoreBridge spoofBridge = new ThemeStoreBridge();
        spoofBridge.onPackageReady(new XposedModuleInterface.PackageReadyParam() {
            @Override public String getPackageName() { return "com.android.thememanager"; }
            @Override public ApplicationInfo getApplicationInfo() { return spoofApp; }
            @Override public ClassLoader getClassLoader() { return AllTests.class.getClassLoader(); }
        });
        check(spoofBridge.logs.stream().anyMatch(s -> s.contains("INACTIVE")),
                "ThemeStoreBridge rejects APK without FLAG_SYSTEM");
    }

    private static void testMultiUserContentRootAndBundle() {
        check("/storage/emulated/0/Android/data/com.android.thememanager/files/MIUI/theme/.data/content/".equals(BridgeManifest.contentRoot(0)),
                "BridgeManifest supports user 0");
        check("/storage/emulated/10/Android/data/com.android.thememanager/files/MIUI/theme/.data/content/".equals(BridgeManifest.contentRoot(10)),
                "BridgeManifest supports secondary user 10");

        String id1 = UUID.randomUUID().toString();
        String id2 = UUID.randomUUID().toString();
        String id3 = UUID.randomUUID().toString();
        String root10 = BridgeManifest.contentRoot(10);

        BridgePolicy.Component singleComp = new BridgePolicy.Component("icons", id1, root10 + "icons/" + id1 + ".mrc", "/data/system/theme/icons");
        BridgePolicy.Candidate singleCand = new BridgePolicy.Candidate(id1, "", "icons", root10 + "icons/" + id1 + ".mrc", "", true, Collections.singletonList(singleComp));
        check(BridgePolicy.matches(singleCand, root10), "BridgePolicy matches multi-user contentRoot");

        BridgePolicy.Component clock2x4 = new BridgePolicy.Component("clock_2x4", id2, root10 + "clock_2x4/" + id2 + ".mrc", "/data/system/theme/clock_2x4");
        BridgePolicy.Component clock3x4 = new BridgePolicy.Component("clock_3x4", id3, root10 + "clock_3x4/" + id3 + ".mrc", "/data/system/theme/clock_3x4");
        BridgePolicy.Candidate bundleWithout3x4 = new BridgePolicy.Candidate(id1, "", "theme", root10 + "theme/" + id1 + ".mrc", "", true, Collections.singletonList(clock2x4));
        check(BridgePolicy.matches(bundleWithout3x4, root10), "BridgePolicy.matches accepts valid bundle");
        check(BridgePolicy.registrationTargets(bundleWithout3x4, clock2x4).size() == 2,
                "registrationTargets synthesizes clock_3x4 when absent");

        BridgePolicy.Candidate bundleWith3x4 = new BridgePolicy.Candidate(id1, "", "theme", root10 + "theme/" + id1 + ".mrc", "", true, Arrays.asList(clock2x4, clock3x4));
        check(BridgePolicy.registrationTargets(bundleWith3x4, clock2x4).size() == 1,
                "registrationTargets does not duplicate clock_3x4 when present");
    }

    private static void testLegacyConfigMigrationAndIdentity() throws Exception {
        check("/data/system/themekeep".equals(ThemeSystemIdentity.CONFIG_DIR), "CONFIG_DIR uses /data/system/themekeep");
        check("/data/system/local_theme_guard".equals(ThemeSystemIdentity.LEGACY_CONFIG_DIR), "LEGACY_CONFIG_DIR keeps migration source");
        check("io.github.clhikari.themekeep".equals(ThemeSystemIdentity.APP_PACKAGE), "APP_PACKAGE uses io.github.clhikari.themekeep");

        String oldFw = sha256Hex("old-fw".getBytes(StandardCharsets.UTF_8));
        String newFw = sha256Hex("new-fw".getBytes(StandardCharsets.UTF_8));
        String compSha = sha256Hex("comp".getBytes(StandardCharsets.UTF_8));
        String legacyRaw = allowlistJson("songyuan", 36, "OS3.0.1.0", oldFw, true, "/data/system/theme/icons", 4, compSha);

        String migrated = GuardStoreManager.buildAllowlistJson(legacyRaw, null, newFw, "songyuan", 37, "OS4.0.4.0");
        GuardPolicy.Control migratedCtrl = GuardPolicy.parseControl(migrated);
        check(migratedCtrl.enabled && migratedCtrl.entries.size() == 1,
                "Auto-migration preserves legacy enabled=true and entries");

        String disabledRaw = allowlistJson("songyuan", 36, "OS3.0.1.0", oldFw, false, "/data/system/theme/icons", 4, compSha);
        String migratedDisabled = GuardStoreManager.buildAllowlistJson(disabledRaw, null, newFw, "songyuan", 37, "OS4.0.4.0");
        check(!GuardPolicy.parseControl(migratedDisabled).enabled,
                "Auto-migration preserves legacy enabled=false");

        String forcedEnabled = GuardStoreManager.buildAllowlistJson(disabledRaw, Boolean.TRUE, newFw, "songyuan", 37, "OS4.0.4.0");
        GuardPolicy.Control forcedCtrl = GuardPolicy.parseControl(forcedEnabled);
        check(forcedCtrl.enabled && forcedCtrl.entries.size() == 1,
                "Explicit override updates enabled flag while retaining legacy entries");

        String corruptMigrated = GuardStoreManager.buildAllowlistJson("{corrupt", null, newFw, "songyuan", 37, "OS4.0.4.0");
        GuardPolicy.Control corruptCtrl = GuardPolicy.parseControl(corruptMigrated);
        check(!corruptCtrl.enabled && corruptCtrl.entries.isEmpty(),
                "Corrupt legacy allowlist falls back safely to clean disabled allowlist");

        for (String invalidCurrent : Arrays.asList("", legacyRaw.replace("\"size\":4", "\"size\":0"))) {
            boolean refused = false;
            try {
                GuardStoreManager.buildAllowlistJson(invalidCurrent, Boolean.TRUE, newFw, "songyuan", 37, "build");
            } catch (IllegalArgumentException expected) {
                refused = true;
            }
            check(refused, "Manual repair refuses to overwrite an invalid existing allowlist");
        }
        Context userInstall = contextWithThemeManager(12001, "/data/app/theme/base.apk", 0);
        boolean identityRejected = false;
        try {
            GuardStoreManager.initializeOrSetEnabled(userInstall, true);
        } catch (IllegalStateException expected) {
            identityRejected = expected.getMessage().contains("安装身份");
        }
        check(identityRejected, "A positive package UID alone cannot authorize root initialization");

        // Regression test: noisy DIAG/CHECK tail must not obscure earlier HOOK_READY in UI status
        GuardStoreManager.Status st = new GuardStoreManager.Status();
        st.currentBootId = "boot-uuid-123";
        st.systemSession = "100:10";
        st.bridgeSession = "200:20";
        StringBuilder noisyEvents = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            noisyEvents.append("{\"event\":\"CHECK\",\"boot_id\":\"boot-uuid-123\",\"cycle\":\"1\",\"data\":{\"path\":\"/data/system/theme/p").append(i).append("\",\"decision\":\"MATCH\"}}\n");
        }
        String cycleEvent = "{\"event\":\"CYCLE_FINISH\",\"boot_id\":\"boot-uuid-123\",\"pid\":100,\"elapsed_ms\":500,\"cycle\":\"1\",\"data\":{\"matched\":46,\"dynamic\":46,\"errors\":0}}\n";
        String readyEvent = "{\"event\":\"HOOK_READY\",\"boot_id\":\"boot-uuid-123\",\"pid\":100,\"elapsed_ms\":300,\"cycle\":null,\"data\":{\"scope\":\"system\"}}\n";
        String noisyMod = "io.github.clhikari.themekeep: DIAG {\"schema\":1}\nio.github.clhikari.themekeep: HASH_MATCH v1.0.0 source=registry matched_checks=1\n";
        String readyMod = "io.github.clhikari.themekeep: [ThemeStoreBridge] HOOK_READY v1.0.0 writer_uid=6101 session=200:20:boot-uuid-123\n";

        GuardStoreManager.applyDiagnosticsAndLogs(st, noisyEvents.toString(), readyEvent, cycleEvent, noisyMod, readyMod);
        check(st.systemHookReady && st.bridgeHookReady && st.lastErrors == 0,
                "GuardStoreManager preserves systemHookReady and bridgeHookReady when diagnostic tail rotates past HOOK_READY");
        check(st.bridgeLogs.size() == 1 && !st.bridgeLogs.get(0).contains(": DIAG {"),
                "GuardStoreManager filters duplicate DIAG JSON out of module log tab");
        GuardStoreManager.applyDiagnosticsAndLogs(st, "", readyEvent, "", "", readyMod
                + "io.github.clhikari.themekeep: [ThemeStoreBridge] INACTIVE initialization failed session=200:20:boot-uuid-123\n"
                + "io.github.clhikari.themekeep: INACTIVE: failed session=100:10:boot-uuid-123\n");
        check(!st.systemHookReady && !st.bridgeHookReady, "Current INACTIVE supersedes journal and module READY");
        GuardStoreManager.applyDiagnosticsAndLogs(st, "", readyEvent.replace("300", "50"), "", "",
                readyMod.replace("boot-uuid-123", "previous-boot") + readyMod.replace("200:20", "200:17")
                + "io.github.clhikari.themekeep: [ThemeStoreBridge] HOOK_READY old unscoped entry\n");
        check(!st.systemHookReady && !st.bridgeHookReady, "Old boot, recycled PID and unscoped logs cannot activate live status");
        long bootWall = dev.themekeep.shared.ProcessSession.bootWallSeconds();
        GuardStoreManager.applyDiagnosticsAndLogs(st, "", readyEvent.replace("boot-uuid-123", "unknown")
                .replace("\"elapsed_ms\":300", "\"elapsed_ms\":300,\"wall_ms\":" + (bootWall * 1000 + 300)),
                "", "", readyMod.replace("boot-uuid-123", "wall-" + bootWall));
        check(st.systemHookReady && st.bridgeHookReady, "Boot-ID denial can use live process plus matching boot time");
        st.bridgeSession = "";
        GuardStoreManager.applyDiagnosticsAndLogs(st, "", "", "", "", readyMod);
        check(!st.bridgeHookReady, "Stopped theme process has no ready signal");
    }

    public static void main(String[] args) throws Exception {
        Path sandbox = Files.createTempDirectory("themekeep_verify");
        try {
            testRegistryProtocol();
            testThemeSystemIdentityAndDynamicUid(sandbox);
            testGuardPolicy();
            testUniversalGuardPolicyAndAndroidFileAccess(sandbox);
            testRegistryPublisherDynamicUid(sandbox);
            testStartupGates(sandbox);
            testMultiUserContentRootAndBundle();
            testLegacyConfigMigrationAndIdentity();
            GateTests.run(sandbox);
            RootStoreFilesTest.run(sandbox);
            dev.themekeep.guard.GuardDiagnosticsTests.run();
            passed += dev.themekeep.app.StoreStatusTests.run();
            dev.themekeep.app.RootShellTests.main(new String[0]);
            System.out.println("ALL_TESTS_PASSED count=" + passed);
        } finally {
            Files.walk(sandbox)
                    .sorted((a, b) -> b.compareTo(a))
                    .forEach(p -> { try { Files.deleteIfExists(p); } catch (Exception ignored) {} });
        }
    }
}
