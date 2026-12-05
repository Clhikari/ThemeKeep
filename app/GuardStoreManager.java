package dev.themekeep.app;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.system.Os;
import android.system.OsConstants;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import dev.themekeep.guard.GuardPolicy;
import dev.themekeep.shared.ProcessSession;
import dev.themekeep.shared.RegistryProtocol;
import dev.themekeep.shared.StoreControlMode;
import dev.themekeep.shared.ThemeSystemIdentity;
import org.json.JSONArray;
import org.json.JSONObject;

/** Inspects runtime state and performs KernelSU/Magisk root initialization for the guard store. */
public final class GuardStoreManager {
    private static final long ROOT_COMMAND_TIMEOUT_MS = 25000L;
    private static final long CLOCK_TICKS_PER_SECOND = Os.sysconf(OsConstants._SC_CLK_TCK);
    private static final String NO_CYCLE_YET = "开机后暂未触发校验周期";

    public static final class ComponentItem {
        public final String path;
        public final String sha256;
        public final long size;
        public final String source;

        public ComponentItem(String path, long size, String sha256, String source) {
            this.path = path;
            this.size = size;
            this.sha256 = sha256;
            this.source = source;
        }
    }

    public static final class Status {
        public boolean allowlistEnabled;
        public boolean allowlistExists;
        public boolean allowlistValid;
        public boolean bridgeHookReady;
        public List<String> bridgeLogs = Collections.emptyList();
        public List<ComponentItem> components = Collections.emptyList();
        public String currentBootId = "";
        public String systemSession = "";
        public String bridgeSession = "";
        public List<String> diagnosticLogs = Collections.emptyList();
        public boolean dirsValid;
        public String storePermissionStatus = "未读取存储权限";
        boolean legacyEnabledMode;
        public int dynamicCount;
        public String frameworkVersion = "";
        public String lastCycleSummary = NO_CYCLE_YET;
        public int lastErrors = -1;
        public boolean migratedFromLegacy;
        public String registryRaw = "";
        public String allowlistRaw = "";
        public String rootError = "";
        public boolean statusReadFailed;
        public String storeError = "";
        public boolean rootGranted;
        public int staticCount;
        public boolean systemHookReady;
        public String themeApkDir = "";
        public int themeManagerUid = -1;
        public boolean themeManagerTrusted;
    }

    private GuardStoreManager() {
    }

    /** Loads full device, root directory, Vector activation, and component status off the UI thread. */
    public static Status loadStatus(Context context) {
        return loadStatusInternal(context, true);
    }

    private static Status loadStatusInternal(Context context, boolean allowAutoMigration) {
        Status status = new Status();
        resolveThemeInfo(context, status);
        int verifiedUid = status.themeManagerTrusted ? status.themeManagerUid : 0;
        String profileRegistryDir = verifiedUid > 0 ? ThemeSystemIdentity.registryDirForUid(verifiedUid) : "";
        String readCommand;
        try {
            readCommand = rootStoreCommand(context, verifiedUid, "read-status-files");
        } catch (Exception e) {
            readCommand = "false";
        }

        String script = ""
                + "echo '===UID==='; id -u; echo ''\n"
                + "echo '===BOOT_ID==='; cat /proc/sys/kernel/random/boot_id 2>/dev/null; echo ''\n"
                + "echo '===VECTOR==='; for mp in /data/adb/modules/*vector*/module.prop /data/adb/modules/*lsp*/module.prop; do [ -r \"$mp\" ] && grep -E '^(name|version|versionCode)=' \"$mp\" 2>/dev/null && break; done; echo ''\n"
                + "echo '===STAT==='; "
                + "for path in '" + ThemeSystemIdentity.CONFIG_DIR + "' '" + ThemeSystemIdentity.DIAGNOSTICS_DIR
                + "' '" + profileRegistryDir + "' '" + ThemeSystemIdentity.CONFIG_PATH
                + "' /data/system /data/system/theme '" + StoreControlMode.LOCK_PATH + "'; do "
                + "row=$(stat -c '%u:%g:%f:%h:%s:%C' \"$path\" 2>/dev/null) || row=MISSING; "
                + "printf '%s\\n' \"$row\"; done\n"
                + "if ! " + readCommand + "; then echo '===STORE_READ_FAILURE==='; echo FAILED; fi\n"
                + diagnosticScript(verifiedUid)
                + "echo '===END==='\n";

        RootShell.Result result = RootShell.execute(script, ROOT_COMMAND_TIMEOUT_MS);
        if (!result.isSuccess()) {
            status.rootGranted = false;
            status.rootError = formatRootFailure(result.stderr);
            status.statusReadFailed = result.outputIncomplete || result.timedOut;
            return status;
        }

        Map<String, String> sections = parseSections(result.stdout);
        String uidStr = trimLine(sections.get("UID"));
        if (!"0".equals(uidStr)) {
            status.rootGranted = false;
            status.rootError = "当前 su 非完整 Root (uid=" + uidStr + ")";
            return status;
        }
        if (!sections.containsKey("END")) {
            status.statusReadFailed = true;
            status.rootError = "Root 状态响应提前结束，请刷新重试。";
            return status;
        }
        status.rootGranted = true;
        status.currentBootId = trimLine(sections.get("BOOT_ID"));
        status.systemSession = trimLine(sections.get("SYSTEM_PROCESS"));
        status.bridgeSession = trimLine(sections.get("BRIDGE_PROCESS"));

        if (sections.containsKey("STORE_READ_FAILURE") || !sections.containsKey("REGISTRY")) {
            status.storeError = "无法完整读取存储状态，请检查 Root 管理器日志后重试";
        }

        status.frameworkVersion = parseVectorVersion(sections.get("VECTOR"));

        String allowlistRaw = sections.get("ALLOWLIST");
        status.allowlistRaw = allowlistRaw == null ? "" : allowlistRaw.trim();
        parseAllowlist(status.allowlistRaw, status);
        parseStatSection(sections.get("STAT"), status);

        String legacyRaw = sections.get("LEGACY_ALLOWLIST");
        legacyRaw = legacyRaw == null ? "" : legacyRaw.trim();
        boolean hasLegacySource = verifiedUid > 0 && ThemeSystemIdentity.REGISTRY_DIR.equals(
                ThemeSystemIdentity.registryDirForUid(verifiedUid)) && !status.allowlistExists && !legacyRaw.isEmpty();
        boolean migrateLegacy = hasLegacySource && !"{invalid".equals(legacyRaw);
        if (allowAutoMigration && verifiedUid > 0 && status.storeError.isEmpty()
                && (migrateLegacy || status.legacyEnabledMode)) {
            try {
                boolean changed = writeStore(context, verifiedUid, migrateLegacy ? "migrate" : "upgrade");
                Status refreshed = loadStatusInternal(context, false);
                refreshed.migratedFromLegacy = migrateLegacy && changed;
                return refreshed;
            } catch (Exception e) {
                status.storeError = e.getMessage();
            }
        }

        String registryRaw = sections.get("REGISTRY");
        status.registryRaw = registryRaw == null ? "" : registryRaw.trim();
        if (status.storeError.isEmpty() && ((status.allowlistExists && !status.allowlistValid)
                || "{invalid".equals(status.registryRaw) || (hasLegacySource && "{invalid".equals(legacyRaw)))) {
            status.storeError = "存储文件无法读取或校验失败，原文件已保留";
        }
        parseRegistryAndMergeComponents(status.registryRaw, status);

        applyDiagnosticsAndLogs(
                status,
                sections.get("EVENTS"),
                sections.get("EVENTS_READY"),
                sections.get("EVENTS_CYCLE"),
                sections.get("MODLOG"),
                sections.get("MOD_READY"));
        if (status.frameworkVersion.isEmpty() || status.frameworkVersion.startsWith("未读取")) {
            String fallbackVec = extractVectorFromLogs(status.bridgeLogs);
            if (!fallbackVec.isEmpty()) {
                status.frameworkVersion = "Vector (" + fallbackVec + ") · API " + io.github.libxposed.api.XposedInterface.API_102;
            }
        }
        return status;
    }

    /** Initializes the trusted store or changes its switch in a serialized root operation. */
    public static String initializeOrSetEnabled(Context context, boolean enabled) throws Exception {
        Status probe = new Status();
        resolveThemeInfo(context, probe);
        if (!probe.themeManagerTrusted) {
            throw new IllegalStateException("未能验证系统版主题商店 (com.android.thememanager) 的安装身份");
        }
        writeStore(context, probe.themeManagerUid, enabled ? "enabled" : "disabled");
        return "已完成目录初始化与权限修复 (主题商店 uid=" + probe.themeManagerUid + ")";
    }

    private static boolean writeStore(Context context, int themeUid, String action) throws Exception {
        RootShell.Result result = RootShell.execute("exec " + rootStoreCommand(context, themeUid, action),
                ROOT_COMMAND_TIMEOUT_MS);
        if (result.isSuccess()) {
            String outcome = result.stdout.trim();
            if ("INIT_OK".equals(outcome)) {
                return true;
            }
            if ("INIT_SKIPPED".equals(outcome)) {
                return false;
            }
        }
        String failure = result.exitCode < 0 ? formatRootFailure(result.stderr) : result.stderr.trim();
        if (failure.isEmpty()) {
            failure = "Root 存储操作未返回完成标记 (exit=" + result.exitCode + ")";
        }
        throw new IllegalStateException("无法更新存储配置：" + failure);
    }

    private static String rootStoreCommand(Context context, int themeUid, String action) throws Exception {
        ApplicationInfo self = context.getPackageManager().getApplicationInfo(ThemeSystemIdentity.APP_PACKAGE, 0);
        String path = self.sourceDir;
        if (!ThemeSystemIdentity.APP_PACKAGE.equals(self.packageName) || path == null
                || !path.startsWith("/") || !path.endsWith(".apk") || path.indexOf(':') >= 0) {
            throw new IllegalStateException("无法读取本应用安装路径");
        }
        String quotedApk = "'" + path.replace("'", "'\\''") + "'";
        return "/system/bin/env CLASSPATH=" + quotedApk + " /system/bin/app_process /system/bin "
                + "dev.themekeep.app.RootStoreFiles " + themeUid + " " + action;
    }

    /** Builds or migrates allowlist JSON; when overrideEnabled is null, preserves legacy enabled state if valid. */
    public static String buildAllowlistJson(
            String existingRaw,
            Boolean overrideEnabled,
            String frameworkSha256,
            String device,
            int sdk,
            String incremental) throws Exception {
        JSONArray existingComponents = new JSONArray();
        boolean resolvedEnabled = overrideEnabled != null && overrideEnabled.booleanValue();
        if (existingRaw != null) {
            try {
                GuardPolicy.Control existing = GuardPolicy.parseControl(existingRaw.trim());
                if (overrideEnabled == null) {
                    resolvedEnabled = existing.enabled;
                }
                for (RegistryProtocol.Entry entry : existing.entries) {
                    existingComponents.put(new JSONObject()
                            .put("path", entry.path)
                            .put("size", entry.size)
                            .put("sha256", entry.sha256));
                }
            } catch (Exception invalid) {
                if (overrideEnabled != null) {
                    throw new IllegalArgumentException("已有白名单格式无效，已保留原文件", invalid);
                }
            }
        }
        JSONObject root = new JSONObject()
                .put("schema", GuardPolicy.SCHEMA)
                .put("enabled", resolvedEnabled)
                .put("device", device)
                .put("sdk", sdk)
                .put("incremental", incremental)
                .put("framework_sha256", frameworkSha256)
                .put("components", existingComponents);
        String formatted = root.toString(2) + "\n";
        GuardPolicy.parseControl(formatted);
        return formatted;
    }

    private static void resolveThemeInfo(Context context, Status status) {
        try {
            PackageManager pm = context.getPackageManager();
            ApplicationInfo info = pm.getApplicationInfo(ThemeSystemIdentity.THEME_MANAGER_PACKAGE, 0);
            status.themeManagerUid = info.uid;
            status.themeApkDir = info.sourceDir == null ? "" : info.sourceDir;
            status.themeManagerTrusted = ThemeSystemIdentity.isTrustedThemeManagerApk(info);
        } catch (Throwable ignored) {
        }
    }

    static void parseStatSection(String statRaw, Status status) {
        status.dirsValid = false;
        status.legacyEnabledMode = false;
        String[] lines = statRaw == null ? new String[0] : statRaw.trim().split("\\r?\\n");
        if (lines.length != 7) {
            status.storePermissionStatus = "未能完整读取存储权限";
            return;
        }
        StatInfo parent = new StatInfo(lines[0]);
        StatInfo diag = new StatInfo(lines[1]);
        StatInfo reg = new StatInfo(lines[2]);
        StatInfo cfg = new StatInfo(lines[3]);
        StatInfo system = new StatInfo(lines[4]);
        StatInfo theme = new StatInfo(lines[5]);
        StatInfo controlLock = new StatInfo(lines[6]);
        int configMode = status.allowlistEnabled ? StoreControlMode.ENABLED : StoreControlMode.DISABLED;

        if (!parent.matches(0, 1000, 040755)) {
            status.storePermissionStatus = "配置目录缺失或权限不符";
        } else if (!status.themeManagerTrusted || status.themeManagerUid <= 0) {
            status.storePermissionStatus = "尚未确认当前用户的系统主题商店";
        } else {
            status.legacyEnabledMode = status.allowlistValid && status.allowlistEnabled
                    && cfg.matches(0, 1000, 0100000 | StoreControlMode.DISABLED) && cfg.links == 1;
            if (!diag.matches(1000, 1000, 040700)) {
                status.storePermissionStatus = "诊断目录缺失或权限不符";
            } else if (!reg.matches(status.themeManagerUid, status.themeManagerUid, 040755)) {
                status.storePermissionStatus = "当前用户的登记目录缺失或权限不符";
            } else if (!status.allowlistValid || !cfg.matches(0, 1000, 0100000 | configMode) || cfg.links != 1) {
                status.storePermissionStatus = "白名单内容、文件类型或权限不符";
            } else if (!controlLock.matches(0, 1000, 0100644) || controlLock.links != 1 || controlLock.size != 0) {
                status.storePermissionStatus = "配置锁缺失或文件属性不符";
            } else if (!system.hasLabel() || !theme.hasLabel() || !parent.hasLabel() || !diag.hasLabel()
                    || !reg.hasLabel() || !cfg.hasLabel() || !controlLock.hasLabel()) {
                status.storePermissionStatus = "无法核实存储目录或配置文件的 SELinux 标签";
            } else if (!system.label.equals(parent.label) || !system.label.equals(diag.label)
                    || !theme.label.equals(reg.label) || !theme.label.equals(cfg.label)
                    || !theme.label.equals(controlLock.label)) {
                status.storePermissionStatus = "存储目录或配置文件的 SELinux 标签与系统参考目录不符";
            } else {
                status.dirsValid = true;
                status.storePermissionStatus = "已核实存储目录和配置文件的属主、权限与 SELinux 标签";
            }
        }
    }

    private static final class StatInfo {
        int gid = -1;
        int mode = -1;
        int uid = -1;
        int links;
        long size;
        String label = "";

        StatInfo(String rawLine) {
            String[] parts = rawLine.trim().split(":", 6);
            if (parts.length == 6) {
                try {
                    uid = Integer.parseInt(parts[0]);
                    gid = Integer.parseInt(parts[1]);
                    mode = Integer.parseInt(parts[2], 16);
                    links = Integer.parseInt(parts[3]);
                    size = Long.parseLong(parts[4]);
                    label = parts[5];
                } catch (NumberFormatException ignored) {
                    mode = -1;
                }
            }
        }

        boolean matches(int expectedUid, int expectedGid, int expectedMode) {
            return uid == expectedUid && gid == expectedGid && mode == expectedMode && links > 0;
        }

        boolean hasLabel() {
            return label.matches("u:object_r:[A-Za-z0-9_]+:s[0-9]+[A-Za-z0-9:.,-]*");
        }
    }

    private static void parseAllowlist(String raw, Status status) {
        if (raw == null || raw.isEmpty()) {
            status.allowlistExists = false;
            status.allowlistValid = false;
            return;
        }
        status.allowlistExists = true;
        try {
            GuardPolicy.Control control = GuardPolicy.parseControl(raw);
            status.allowlistValid = true;
            status.allowlistEnabled = control.enabled;
            status.staticCount = control.entries.size();
            ArrayList<ComponentItem> list = new ArrayList<>();
            for (RegistryProtocol.Entry entry : control.entries) {
                list.add(new ComponentItem(entry.path, entry.size, entry.sha256, "静态白名单"));
            }
            status.components = list;
        } catch (Exception ignored) {
            status.allowlistValid = false;
        }
    }

    static void parseRegistryAndMergeComponents(String raw, Status status) {
        if (raw == null || raw.isEmpty()) {
            return;
        }
        try {
            RegistryProtocol.Document registry = RegistryProtocol.parseStored(raw, status.themeManagerUid);
            ArrayList<ComponentItem> merged = new ArrayList<>();
            for (RegistryProtocol.Entry entry : registry.entries) {
                merged.add(new ComponentItem(entry.path, entry.size, entry.sha256, "动态登记"));
            }
            status.dynamicCount = registry.entries.size();
            merged.addAll(status.components);
            status.components = merged;
        } catch (Exception invalid) {
            if (status.storeError.isEmpty()) {
                status.storeError = "当前用户的登记文件校验失败，原文件已保留";
            }
        }
    }

    private static String diagnosticScript(int themeUid) {
        return "process_session() {\n"
                + "  for p in $(pidof \"$1\" 2>/dev/null); do\n"
                + "    uid=$(sed -n 's/^Uid:[[:space:]]*\\([0-9][0-9]*\\).*/\\1/p' /proc/$p/status 2>/dev/null)\n"
                + "    [ \"$uid\" = \"$2\" ] || continue\n"
                + "    ticks=$(sed 's/^.*) //' /proc/$p/stat 2>/dev/null | cut -d' ' -f20)\n"
                + "    case \"$ticks\" in ''|*[!0-9]*) continue;; esac\n"
                + "    echo \"$p:$ticks\"; return\n"
                + "  done\n}\n"
                + "sys=$(process_session system_server 1000); app=$(process_session com.android.thememanager " + themeUid + ")\n"
                + "echo '===SYSTEM_PROCESS==='; echo \"$sys\"; echo '===BRIDGE_PROCESS==='; echo \"$app\"\n"
                + "journals() { for f in events.2.jsonl events.1.jsonl events.jsonl; do "
                + "f='" + ThemeSystemIdentity.DIAGNOSTICS_DIR + "/'\"$f\"; [ -f \"$f\" ] && [ ! -L \"$f\" ] && cat \"$f\"; done; }\n"
                + "echo '===EVENTS==='; journals 2>/dev/null | tail -n 30; echo ''\n"
                + "echo '===EVENTS_READY==='; journals 2>/dev/null | grep -F '\"event\":\"HOOK_READY\"' | tail -n 10; echo ''\n"
                + "echo '===EVENTS_CYCLE==='; journals 2>/dev/null | grep -E '\"event\":\"(CYCLE_FINISH|POST_EXECUTE)\"' | tail -n 4; echo ''\n"
                + "files=$(ls -1t /data/adb/lspd/log/modules_*.log 2>/dev/null); latest=$(echo \"$files\" | head -n 1)\n"
                + "echo '===MODLOG==='; if [ -n \"$latest\" ]; then grep -iE 'dev\\.themekeep|\\[ThemeStoreBridge\\]' \"$latest\" 2>/dev/null "
                + "| grep -v ': DIAG {' | tail -n 30 | cut -b 1-2048; fi; echo ''\n"
                + "echo '===MOD_READY==='; for s in \"$sys\" \"$app\"; do [ -n \"$s\" ] || continue; for file in $files; do "
                + "last=$(grep -F \" session=$s:\" \"$file\" 2>/dev/null | grep -E '(HOOK_READY|INACTIVE|SYSTEM_START|PACKAGE_READY)' | tail -n 1 | cut -b 1-2048); "
                + "if [ -n \"$last\" ]; then echo \"$last\"; break; fi; done; done; echo ''\n";
    }

    /** Uses historical records for display and current-process lifecycle signals for readiness. */
    public static void applyDiagnosticsAndLogs(
            Status status,
            String eventsRaw,
            String eventsReadyRaw,
            String eventsCycleRaw,
            String modLogsRaw,
            String modReadyRaw) {
        status.systemHookReady = false;
        status.bridgeHookReady = false;
        status.lastCycleSummary = NO_CYCLE_YET;
        status.lastErrors = -1;
        status.diagnosticLogs = Collections.emptyList();
        status.bridgeLogs = Collections.emptyList();
        parseEvents(eventsCycleRaw, status, false);
        parseEvents(eventsReadyRaw, status, false);
        parseEvents(eventsRaw, status, true);
        parseModuleLogs(modLogsRaw, status, true);
        parseModuleLogs(modReadyRaw, status, false);
    }

    private static void parseEvents(String raw, Status status, boolean collectDisplay) {
        if (raw == null || raw.trim().isEmpty()) {
            return;
        }
        ArrayList<String> lines = new ArrayList<>();
        String[] split = raw.trim().split("\\r?\\n");
        for (int i = split.length - 1; i >= 0; i--) {
            String line = split[i].trim();
            if (line.isEmpty()) {
                continue;
            }
            try {
                JSONObject obj = new JSONObject(line);
                String event = obj.optString("event", "");
                String boot = obj.optString("boot_id", "");
                boolean current = isCurrentSystemEvent(status, boot, obj);
                if (current && ("HOOK_READY".equals(event) || "CYCLE_START".equals(event)
                        || "CYCLE_FINISH".equals(event) || "POST_EXECUTE".equals(event))) {
                    status.systemHookReady = true;
                }
                if (("CYCLE_FINISH".equals(event) || "POST_EXECUTE".equals(event))
                        && NO_CYCLE_YET.equals(status.lastCycleSummary)) {
                    JSONObject data = obj.optJSONObject("data");
                    if (data != null) {
                        int matched = data.optInt("matched", 0);
                        int dynamic = data.optInt("dynamic", 0);
                        int errors = data.optInt("errors", 0);
                        if (current) status.lastErrors = errors;
                        String tag = current ? "本次运行" : "最近记录";
                        status.lastCycleSummary = tag + ": matched=" + matched + " · dynamic=" + dynamic + " · errors=" + errors;
                    }
                }
                if (collectDisplay && lines.size() < 20) {
                    String cycle = obj.isNull("cycle") ? "-" : obj.optString("cycle", "-");
                    lines.add(event + " [cycle=" + cycle + "] boot=" + shortBoot(boot) + " " + summarizeData(obj.optJSONObject("data")));
                }
            } catch (Exception ignored) {
            }
        }
        if (collectDisplay) {
            status.diagnosticLogs = lines;
        }
    }

    private static boolean isCurrentSystemEvent(Status status, String boot, JSONObject event) {
        long elapsed = event.optLong("elapsed_ms", -1L);
        if (elapsed < 0 || CLOCK_TICKS_PER_SECOND <= 0) return false;
        if (!boot.isEmpty() && !"unknown".equals(boot) && !status.currentBootId.isEmpty()) {
            if (!boot.equals(status.currentBootId)) return false;
        } else {
            long wall = event.optLong("wall_ms", -1L);
            if (wall < elapsed || !matchesBootWall((wall - elapsed) / 1000L)) return false;
        }
        String pid = Integer.toString(event.optInt("pid", -1));
        if (!status.systemSession.startsWith(pid + ":")) return false;
        try {
            long startTicks = Long.parseLong(status.systemSession.substring(pid.length() + 1));
            return elapsed >= startTicks * 1000L / CLOCK_TICKS_PER_SECOND;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    private static boolean matchesSession(String line, String process, String boot) {
        if (process.isEmpty()) return false;
        String prefix = " session=" + process + ":";
        int at = line.lastIndexOf(prefix);
        if (at < 0) return false;
        String loggedBoot = line.substring(at + prefix.length());
        if (loggedBoot.startsWith("wall-")) {
            try {
                long seconds = Long.parseLong(loggedBoot.substring(5));
                return matchesBootWall(seconds);
            } catch (NumberFormatException ignored) {
                return false;
            }
        }
        return !boot.isEmpty() && !"unknown".equals(boot) && loggedBoot.equals(boot);
    }

    private static boolean matchesBootWall(long seconds) {
        long observed = ProcessSession.bootWallSeconds();
        return seconds >= observed - 2 && seconds <= observed + 2;
    }

    private static void parseModuleLogs(String raw, Status status, boolean collectDisplay) {
        if (raw == null || raw.trim().isEmpty()) {
            return;
        }
        ArrayList<String> lines = new ArrayList<>();
        String[] split = raw.trim().split("\\r?\\n");
        for (String rawLine : split) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (matchesSession(line, status.systemSession, status.currentBootId)) {
                if (line.contains(ThemeSystemIdentity.APP_PACKAGE + ": HOOK_READY")) status.systemHookReady = true;
                if (line.contains(ThemeSystemIdentity.APP_PACKAGE + ": INACTIVE")
                        || line.contains(ThemeSystemIdentity.APP_PACKAGE + ": SYSTEM_START")) status.systemHookReady = false;
            }
            if (matchesSession(line, status.bridgeSession, status.currentBootId)) {
                if (line.contains(ThemeSystemIdentity.BRIDGE_LOG_PREFIX + "HOOK_READY")) status.bridgeHookReady = true;
                if (line.contains(ThemeSystemIdentity.BRIDGE_LOG_PREFIX + "INACTIVE")
                        || line.contains(ThemeSystemIdentity.BRIDGE_LOG_PREFIX + "PACKAGE_READY")) status.bridgeHookReady = false;
            }
            if (collectDisplay && !line.contains(": DIAG {")) lines.add(line);
        }
        if (collectDisplay) {
            Collections.reverse(lines);
            status.bridgeLogs = lines.subList(0, Math.min(25, lines.size()));
        }
    }

    private static String summarizeData(JSONObject data) {
        if (data == null || data.length() == 0) {
            return "";
        }
        if (data.has("matched")) {
            return "matched=" + data.optInt("matched") + " dynamic=" + data.optInt("dynamic") + " errors=" + data.optInt("errors");
        }
        if (data.has("scope")) {
            return "scope=" + data.optString("scope");
        }
        if (data.has("path")) {
            return data.optString("path") + " " + data.optString("decision", "");
        }
        return data.toString();
    }

    private static String shortBoot(String boot) {
        if (boot == null || boot.length() <= 8) {
            return boot == null ? "" : boot;
        }
        return boot.substring(0, 8);
    }

    private static String extractVectorFromLogs(List<String> logs) {
        for (String line : logs) {
            int idx = line.indexOf("vector=");
            if (idx >= 0) {
                String rest = line.substring(idx + 7).trim();
                int end = 0;
                while (end < rest.length() && Character.isDigit(rest.charAt(end))) {
                    end++;
                }
                if (end > 0) {
                    return rest.substring(0, end);
                }
            }
        }
        return "";
    }

    private static String parseVectorVersion(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return "";
        }
        String name = "";
        String ver = "";
        String code = "";
        for (String line : raw.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("name=")) {
                name = trimmed.substring(5).trim();
            } else if (trimmed.startsWith("version=")) {
                ver = trimmed.substring(8).trim();
            } else if (trimmed.startsWith("versionCode=")) {
                code = trimmed.substring(12).trim();
            }
        }
        if (!ver.isEmpty()) {
            String prefix = name.isEmpty() ? "" : (name + " ");
            return prefix + ver + " · API " + io.github.libxposed.api.XposedInterface.API_102;
        }
        if (!code.isEmpty()) {
            String prefix = name.isEmpty() ? "Framework " : (name + " ");
            return prefix + "(" + code + ") · API " + io.github.libxposed.api.XposedInterface.API_102;
        }
        return "";
    }


    private static Map<String, String> parseSections(String stdout) {
        LinkedHashMap<String, String> map = new LinkedHashMap<>();
        if (stdout == null) {
            return map;
        }
        String currentKey = null;
        StringBuilder currentVal = new StringBuilder();
        for (String line : stdout.split("\\r?\\n")) {
            if (line.startsWith("===") && line.endsWith("===") && line.length() > 6) {
                if (currentKey != null) {
                    map.put(currentKey, currentVal.toString());
                }
                currentKey = line.substring(3, line.length() - 3);
                currentVal.setLength(0);
            } else if (currentKey != null) {
                currentVal.append(line).append('\n');
            }
        }
        if (currentKey != null) {
            map.put(currentKey, currentVal.toString());
        }
        return map;
    }

    private static String formatRootFailure(String rawErr) {
        String err = rawErr == null ? "" : rawErr.trim();
        if (err.contains("Permission denied") || err.contains("error=13")) {
            return "未授权 Root：请在 KernelSU / Magisk 管理器中为本应用开启超级用户权限后重试";
        }
        if (err.contains("No such file") || err.contains("error=2")) {
            return "未检测到 su：当前设备可能未 Root 或未启用超级用户支持";
        }
        return err.isEmpty() ? "未获取到 Root 权限" : ("Root 执行失败: " + err);
    }

    private static String trimLine(String s) {
        return s == null ? "" : s.trim();
    }
}
