package dev.themekeep.shared;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/* JADX INFO: loaded from: classes.dex */
public final class RegistryProtocol {
    public static final String BOOT_ANIMATION_PATH = "/data/system/theme/boots/bootanimation.zip";
    public static final int MAX_ENTRIES = 512;
    public static final long MAX_FILE_BYTES = 536870912;
    public static final long MAX_INCOMING_BYTES = 2147483648L;
    public static final int MAX_INCOMING_ENTRIES = 256;
    public static final int MAX_REGISTRY_BYTES = 524288;
    public static final long MAX_TOTAL_BYTES = 4294967296L;
    public static final long MIN_FRAMEWORK_VERSION_CODE = 3114L;
    public static final String ROOT = "/data/system/theme/";
    public static final int SCHEMA = 2;

    public interface ActiveMatcher {
        boolean matches(Entry entry) throws Exception;
    }

    /** Runtime device, OS build, and framework digest snapshot bound to registry documents. */
    public static final class Environment {
        public final String device;
        public final String frameworkSha256;
        public final String incremental;
        public final int sdk;

        public Environment(String str, int i, String str2, String str3) {
            if (!validEnvironment(str, i, str2) || !validSha256(str3)) {
                throw new IllegalArgumentException("invalid environment");
            }
            this.device = str;
            this.sdk = i;
            this.incremental = str2;
            this.frameworkSha256 = str3;
        }
    }

    /** Signals a schema-valid registry document created under a different OS or framework build. */
    public static final class EnvironmentMismatchException extends IllegalArgumentException {
        public final boolean enabled;
        public final List<Entry> entries;

        public EnvironmentMismatchException(boolean z, List<Entry> list) {
            super("registry environment mismatch");
            this.enabled = z;
            this.entries = Collections.unmodifiableList(new ArrayList<>(list));
        }
    }

    private RegistryProtocol() {
    }

    public static final class Entry {
        public final String path;
        public final String sha256;
        public final long size;

        public Entry(String str, long j, String str2) {
            this.path = str;
            this.size = j;
            this.sha256 = str2;
        }

        public String key() {
            return this.path + "\n" + this.size + "\n" + this.sha256;
        }
    }

    public static final class Document {
        public final boolean enabled;
        public final List<Entry> entries;
        public final String generation;

        public Document(boolean z, String str, List<Entry> list) {
            this.enabled = z;
            this.generation = str;
            this.entries = Collections.unmodifiableList(new ArrayList(list));
        }
    }

    public static boolean permittedPath(String str) {
        if (str != null && str.startsWith("/data/system/theme/") && str.length() <= 512) {
            if (BOOT_ANIMATION_PATH.equals(str)) {
                return true;
            }
            String strSubstring = str.substring(19);
            if (!strSubstring.isEmpty() && !strSubstring.endsWith("/")) {
                for (String str2 : strSubstring.split("/", -1)) {
                    if (!str2.matches("[A-Za-z0-9_][A-Za-z0-9_.-]*")) {
                        return false;
                    }
                    String lowerCase = str2.toLowerCase(Locale.ROOT);
                    if (lowerCase.equals("rights") || lowerCase.startsWith("rights.") || lowerCase.equals("boots") || lowerCase.contains("rearscreen") || lowerCase.contains("rear_screen") || lowerCase.contains("rear-screen") || lowerCase.contains("backscreen") || lowerCase.contains("back_screen") || lowerCase.contains("back-screen") || lowerCase.contains("bootanimation") || lowerCase.contains("boot_animation") || lowerCase.equals("runtime") || lowerCase.startsWith("runtime.")) {
                        return false;
                    }
                }
                return true;
            }
        }
        return false;
    }

    public static boolean stockWhitelisted(String str) {
        if (str != null && str.startsWith("/data/system/theme/")) {
            String strSubstring = str.substring(19);
            String[] strArr = {"wallpaper", "lock_wallpaper", "miwallpaper_preview", "alarmringtone", "boots/bootaudio.mp3", "config.config", ".runtime", "ringtones", "rights", "compatibility-v8", "large_icons", "market", "ai_icon", "rearScreenWhite"};
            for (int i = 0; i < 14; i++) {
                String str2 = strArr[i];
                if (strSubstring.equals(str2)) {
                    return true;
                }
                if (strSubstring.startsWith(str2 + "/")) {
                    return true;
                }
            }
        }
        return false;
    }

    public static void validateEntries(List<Entry> list) {
        validateEntries(list, MAX_ENTRIES, MAX_TOTAL_BYTES);
    }

    public static void validateIncoming(List<Entry> list) {
        validateEntries(list, MAX_INCOMING_ENTRIES, MAX_INCOMING_BYTES);
    }

    private static void validateEntries(List<Entry> list, int i, long j) {
        if (list == null || list.size() > i) {
            throw new IllegalArgumentException("entry count");
        }
        HashSet hashSet = new HashSet();
        long j2 = 0;
        for (Entry entry : list) {
            if (entry == null || !permittedPath(entry.path) || entry.size <= 0 || entry.size > 536870912 || entry.sha256 == null || !entry.sha256.matches("[0-9a-f]{64}") || !hashSet.add(entry.key())) {
                throw new IllegalArgumentException("invalid or duplicate entry");
            }
            if (j2 > j - entry.size) {
                throw new IllegalArgumentException("aggregate limit");
            }
            j2 += entry.size;
        }
    }

    private static void generation(String str) {
        if (str == null || !str.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) {
            throw new IllegalArgumentException("generation");
        }
    }

    public static boolean validEnvironmentText(String str) {
        return str != null && !str.isEmpty() && str.length() <= 256;
    }

    public static boolean validSha256(String str) {
        return str != null && str.matches("[0-9a-f]{64}");
    }

    public static boolean validEnvironment(String str, int i, String str2) {
        return validEnvironmentText(str) && i > 0 && validEnvironmentText(str2);
    }

    public static Document parse(String str, Environment environment, int expectedWriterUid) throws Exception {
        if (environment == null) {
            throw new IllegalArgumentException("null environment");
        }
        return parseDocument(str, environment, expectedWriterUid);
    }

    /** Inspects an on-disk registry, including valid documents retained after an OS update. */
    public static Document parseStored(String str, int expectedWriterUid) throws Exception {
        return parseDocument(str, null, expectedWriterUid);
    }

    private static Document parseDocument(String str, Environment environment, int expectedWriterUid) throws Exception {
        if (expectedWriterUid <= 0) {
            throw new IllegalArgumentException("invalid writer uid");
        }
        if (str == null || str.length() > MAX_REGISTRY_BYTES || str.getBytes(StandardCharsets.UTF_8).length > MAX_REGISTRY_BYTES) {
            throw new IllegalArgumentException("registry size");
        }
        StrictJson.validate(str);
        JSONObject jSONObject = new JSONObject(str);
        exactKeys(jSONObject, "schema", "enabled", "device", "sdk", "incremental", "framework_sha256", "writer_uid", "generation", "components");
        long sdk = integer(jSONObject.get("sdk"));
        Object deviceObj = jSONObject.get("device");
        Object incrementalObj = jSONObject.get("incremental");
        Object frameworkObj = jSONObject.get("framework_sha256");
        if (integer(jSONObject.get("schema")) != SCHEMA
                || sdk <= 0
                || sdk > Integer.MAX_VALUE
                || integer(jSONObject.get("writer_uid")) != expectedWriterUid
                || !(jSONObject.get("enabled") instanceof Boolean)
                || !(deviceObj instanceof String)
                || !validEnvironmentText((String) deviceObj)
                || !(incrementalObj instanceof String)
                || !validEnvironmentText((String) incrementalObj)
                || !(frameworkObj instanceof String)
                || !validSha256((String) frameworkObj)
                || !(jSONObject.get("generation") instanceof String)
                || !(jSONObject.get("components") instanceof JSONArray)) {
            throw new IllegalArgumentException("registry environment/schema");
        }
        boolean enabled = jSONObject.getBoolean("enabled");
        String str2 = (String) jSONObject.get("generation");
        generation(str2);
        JSONArray jSONArray = jSONObject.getJSONArray("components");
        if (jSONArray.length() > MAX_ENTRIES) {
            throw new IllegalArgumentException("entry count");
        }
        ArrayList arrayList = new ArrayList();
        for (int i = 0; i < jSONArray.length(); i++) {
            JSONObject jSONObject2 = jSONArray.getJSONObject(i);
            exactKeys(jSONObject2, "path", "size", "sha256");
            if (!(jSONObject2.get("path") instanceof String) || !(jSONObject2.get("sha256") instanceof String)) {
                throw new IllegalArgumentException("entry types");
            }
            arrayList.add(new Entry((String) jSONObject2.get("path"), integer(jSONObject2.get("size")), (String) jSONObject2.get("sha256")));
        }
        validateEntries(arrayList);
        if (environment != null && (sdk != environment.sdk
                || !environment.device.equals(deviceObj)
                || !environment.incremental.equals(incrementalObj)
                || !environment.frameworkSha256.equals(frameworkObj))) {
            throw new EnvironmentMismatchException(enabled, arrayList);
        }
        return new Document(enabled, str2, arrayList);
    }

    public static String serialize(Document document, Environment environment, int writerUid) throws Exception {
        if (document == null) {
            throw new IllegalArgumentException("null document");
        }
        if (environment == null) {
            throw new IllegalArgumentException("null environment");
        }
        if (writerUid <= 0) {
            throw new IllegalArgumentException("invalid writer uid");
        }
        generation(document.generation);
        validateEntries(document.entries);
        JSONArray jSONArray = new JSONArray();
        for (Entry entry : document.entries) {
            jSONArray.put(new JSONObject().put("path", entry.path).put("size", entry.size).put("sha256", entry.sha256));
        }
        String string = new JSONObject()
                .put("schema", SCHEMA)
                .put("enabled", document.enabled)
                .put("device", environment.device)
                .put("sdk", environment.sdk)
                .put("incremental", environment.incremental)
                .put("framework_sha256", environment.frameworkSha256)
                .put("writer_uid", writerUid)
                .put("generation", document.generation)
                .put("components", jSONArray)
                .toString();
        parse(string, environment, writerUid);
        return string + "\n";
    }

    public static List<Entry> mergeActive(List<Entry> list, List<Entry> list2, ActiveMatcher activeMatcher) throws Exception {
        validateEntries(list);
        validateIncoming(list2);
        if (activeMatcher == null) {
            throw new IllegalArgumentException("matcher missing");
        }
        LinkedHashMap linkedHashMap = new LinkedHashMap();
        for (Entry entry : list) {
            if (activeMatcher.matches(entry)) {
                linkedHashMap.put(entry.key(), entry);
            }
        }
        for (Entry entry2 : list2) {
            linkedHashMap.put(entry2.key(), entry2);
        }
        ArrayList arrayList = new ArrayList(linkedHashMap.values());
        validateEntries(arrayList);
        return arrayList;
    }

    private static long integer(Object obj) {
        if ((obj instanceof Integer) || (obj instanceof Long)) {
            return ((Number) obj).longValue();
        }
        throw new IllegalArgumentException("integer expected");
    }

    private static void exactKeys(JSONObject jSONObject, String... strArr) throws Exception {
        HashSet hashSet = new HashSet();
        Collections.addAll(hashSet, strArr);
        Iterator<String> itKeys = jSONObject.keys();
        while (itKeys.hasNext()) {
            if (!hashSet.remove(itKeys.next())) {
                throw new IllegalArgumentException("extra key");
            }
        }
        if (!hashSet.isEmpty()) {
            throw new IllegalArgumentException("missing key");
        }
    }
}
