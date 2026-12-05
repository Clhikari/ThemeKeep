package dev.themekeep.guard;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import dev.themekeep.shared.RegistryProtocol;
import dev.themekeep.shared.StrictJson;
import org.json.JSONArray;
import org.json.JSONObject;

/* JADX INFO: loaded from: classes.dex */
public final class GuardPolicy {
    public static final int MAX_CONFIG_BYTES = 65536;
    public static final int MAX_ENTRIES = 64;
    public static final long MAX_FILE_BYTES = 134217728;
    public static final long MAX_TOTAL_BYTES = 536870912;
    public static final String RIGHTS_ROOT = "/data/system/theme/rights";
    public static final int SCHEMA = 1;
    public static final String THEME_ROOT = "/data/system/theme/";
    private final FileAccess files;

    public enum Decision {
        MATCH,
        INACTIVE,
        NOT_LISTED,
        WRONG_RIGHTS,
        BAD_PATH,
        HASH_MISMATCH,
        INVALID_CONFIG,
        IO_ERROR
    }

    public interface FileAccess {
        String readTrustedConfig() throws Exception;

        String stableSha256(String str, long j) throws Exception;
    }

    public static final class Control {
        public final boolean enabled;
        public final List<RegistryProtocol.Entry> entries;

        private Control(boolean z, List<RegistryProtocol.Entry> list) {
            this.enabled = z;
            this.entries = list;
        }
    }

    public static Control parseControl(String str) throws Exception {
        if (str == null || str.length() > MAX_CONFIG_BYTES) {
            throw new IllegalArgumentException("config size");
        }
        StrictJson.validate(str);
        JSONObject jSONObject = new JSONObject(str);
        exactKeys(jSONObject, "schema", "enabled", "device", "sdk", "incremental", "framework_sha256", "components");
        long sdk = integer(jSONObject.get("sdk"));
        Object deviceObj = jSONObject.get("device");
        Object incrementalObj = jSONObject.get("incremental");
        Object frameworkObj = jSONObject.get("framework_sha256");
        if (integer(jSONObject.get("schema")) != SCHEMA
                || !(jSONObject.get("enabled") instanceof Boolean)
                || sdk <= 0
                || sdk > Integer.MAX_VALUE
                || !(deviceObj instanceof String)
                || !RegistryProtocol.validEnvironmentText((String) deviceObj)
                || !(incrementalObj instanceof String)
                || !RegistryProtocol.validEnvironmentText((String) incrementalObj)
                || !(frameworkObj instanceof String)
                || !RegistryProtocol.validSha256((String) frameworkObj)) {
            throw new IllegalArgumentException("config environment");
        }
        JSONArray jSONArray = jSONObject.getJSONArray("components");
        if (jSONArray.length() > MAX_ENTRIES) {
            throw new IllegalArgumentException("entry count");
        }
        HashSet hashSet = new HashSet();
        ArrayList arrayList = new ArrayList();
        long totalBytes = 0;
        for (int i = 0; i < jSONArray.length(); i++) {
            JSONObject jSONObject2 = jSONArray.getJSONObject(i);
            exactKeys(jSONObject2, "path", "sha256", "size");
            Object obj = jSONObject2.get("path");
            Object obj2 = jSONObject2.get("sha256");
            Object obj3 = jSONObject2.get("size");
            if (!(obj instanceof String) || !(obj2 instanceof String)) {
                throw new IllegalArgumentException("entry types");
            }
            String path = (String) obj;
            String sha256 = (String) obj2;
            long size = integer(obj3);
            if (!permittedPath(path) || !hashSet.add(path) || !RegistryProtocol.validSha256(sha256) || size <= 0 || size > MAX_FILE_BYTES || totalBytes > MAX_TOTAL_BYTES - size) {
                throw new IllegalArgumentException("entry bounds");
            }
            totalBytes += size;
            arrayList.add(new RegistryProtocol.Entry(path, size, sha256));
        }
        return new Control(jSONObject.getBoolean("enabled"), arrayList);
    }

    public GuardPolicy(FileAccess fileAccess) {
        this.files = fileAccess;
    }

    public static boolean expectedEnvironment(String str, int i, String str2) {
        return RegistryProtocol.validEnvironment(str, i, str2);
    }

    public static boolean permittedPath(String str) {
        if (str != null && str.startsWith("/data/system/theme/") && str.length() <= 512) {
            String strSubstring = str.substring(19);
            if (!strSubstring.isEmpty() && !strSubstring.endsWith("/")) {
                for (String str2 : strSubstring.split("/", -1)) {
                    if (!str2.matches("[A-Za-z0-9_][A-Za-z0-9_.-]*")) {
                        return false;
                    }
                    String lowerCase = str2.toLowerCase(Locale.ROOT);
                    if (lowerCase.equals("rights") || lowerCase.startsWith("rights.") || lowerCase.contains("rearscreen") || lowerCase.contains("rear_screen") || lowerCase.contains("rear-screen") || lowerCase.contains("backscreen") || lowerCase.contains("back_screen") || lowerCase.contains("back-screen") || lowerCase.contains("bootanimation") || lowerCase.contains("boot_animation") || lowerCase.equals("runtime") || lowerCase.startsWith("runtime.")) {
                        return false;
                    }
                }
                return true;
            }
        }
        return false;
    }

    public Decision decide(String str, String str2) {
        if (!RIGHTS_ROOT.equals(str2) && !"/data/system/theme/rights/".equals(str2)) {
            return Decision.WRONG_RIGHTS;
        }
        if (!permittedPath(str)) {
            return Decision.BAD_PATH;
        }
        try {
            String trustedConfig = this.files.readTrustedConfig();
            if (trustedConfig == null) {
                return Decision.INACTIVE;
            }
            Control control;
            try {
                control = parseControl(trustedConfig);
            } catch (Exception unused) {
                return Decision.INVALID_CONFIG;
            }
            if (!control.enabled || control.entries.isEmpty()) {
                return Decision.INACTIVE;
            }
            RegistryProtocol.Entry matched = null;
            for (RegistryProtocol.Entry entry : control.entries) {
                if (str.equals(entry.path)) {
                    matched = entry;
                    break;
                }
            }
            if (matched == null) {
                return Decision.NOT_LISTED;
            }
            try {
                return matched.sha256.equals(this.files.stableSha256(str, matched.size)) ? Decision.MATCH : Decision.HASH_MISMATCH;
            } catch (Exception unused2) {
                return Decision.IO_ERROR;
            }
        } catch (Exception unused3) {
            return Decision.IO_ERROR;
        }
    }

    private static long integer(Object obj) {
        if ((obj instanceof Integer) || (obj instanceof Long)) {
            return ((Number) obj).longValue();
        }
        throw new IllegalArgumentException("integer expected");
    }

    private static void exactKeys(JSONObject jSONObject, String... strArr) throws Exception {
        HashSet hashSet = new HashSet();
        for (String str : strArr) {
            hashSet.add(str);
        }
        Iterator<String> itKeys = jSONObject.keys();
        while (itKeys.hasNext()) {
            if (!hashSet.remove(itKeys.next())) {
                throw new IllegalArgumentException("unexpected key");
            }
        }
        if (!hashSet.isEmpty()) {
            throw new IllegalArgumentException("missing key");
        }
    }
}
