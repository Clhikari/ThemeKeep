package dev.themekeep.guard;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import dev.themekeep.shared.RegistryProtocol;

/* JADX INFO: loaded from: classes.dex */
public final class DiagnosticEvents {
    public static final String VERSION = "1.0.0";
    private final String boot;
    private final Clock clock;
    private final int pid;
    private final Sink sink;

    public interface Clock {
        long awake();

        long elapsed();

        long wall();
    }

    public interface Sink {
        void append(String str) throws Exception;
    }

    public DiagnosticEvents(Sink sink, Clock clock, String str, int i) {
        this.sink = sink;
        this.clock = clock;
        this.boot = str;
        this.pid = i;
    }

    public String emit(String str, String str2, Map<String, Object> map) throws Exception {
        LinkedHashMap linkedHashMap = new LinkedHashMap();
        linkedHashMap.put("schema", 1);
        linkedHashMap.put("version", VERSION);
        linkedHashMap.put("event", str);
        linkedHashMap.put("boot_id", this.boot);
        linkedHashMap.put("pid", Integer.valueOf(this.pid));
        linkedHashMap.put("uid", 1000);
        linkedHashMap.put("wall_ms", Long.valueOf(this.clock.wall()));
        linkedHashMap.put("elapsed_ms", Long.valueOf(this.clock.elapsed()));
        linkedHashMap.put("awake_ms", Long.valueOf(this.clock.awake()));
        linkedHashMap.put("cycle", str2);
        linkedHashMap.put("data", map);
        String strJson = json(linkedHashMap);
        if (strJson.length() > 16000) {
            throw new IllegalArgumentException("event too large");
        }
        this.sink.append(strJson);
        return strJson;
    }

    public static Map<String, Object> fields(Object... objArr) {
        LinkedHashMap linkedHashMap = new LinkedHashMap();
        int i = 0;
        while (true) {
            int i2 = i + 1;
            if (i2 >= objArr.length) {
                return linkedHashMap;
            }
            linkedHashMap.put((String) objArr[i], objArr[i2]);
            i += 2;
        }
    }

    public static String path(Object obj) {
        if (!(obj instanceof String)) {
            return "<non-string>";
        }
        String str = (String) obj;
        return RegistryProtocol.permittedPath(str) ? str : "<outside-reviewed-paths>";
    }

    public static Object nativeReason(Object obj) {
        if (obj == null) {
            return null;
        }
        if (obj instanceof Enum) {
            return ((Enum) obj).name();
        }
        return ((obj instanceof Number) || (obj instanceof Boolean)) ? obj : obj.getClass().getName();
    }

    public static Map<String, Object> fault(DiagnosticFault diagnosticFault) {
        ArrayList arrayList = new ArrayList();
        Iterator<DiagnosticFault> it = diagnosticFault.related.iterator();
        while (it.hasNext()) {
            arrayList.add(fault(it.next()));
        }
        return fields("stage", diagnosticFault.stage, "target_path", diagnosticFault.path, "read_resource", diagnosticFault.resource, "exception", diagnosticFault.exceptionClass, "reason", diagnosticFault.reason, "errno", diagnosticFault.errno, "operation", diagnosticFault.operation, "relation", diagnosticFault.relation, "attempt", Integer.valueOf(diagnosticFault.attempt), "duration_ns", Long.valueOf(diagnosticFault.elapsedNanos), "related", arrayList);
    }

    public static String json(Object obj) {
        if (obj == null) {
            return "null";
        }
        if ((obj instanceof Number) || (obj instanceof Boolean)) {
            return obj.toString();
        }
        boolean z = true;
        if (obj instanceof Map) {
            StringBuilder sb = new StringBuilder("{");
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) obj).entrySet()) {
                if (!z) {
                    sb.append(',');
                }
                sb.append(quote(String.valueOf(entry.getKey())));
                sb.append(':');
                sb.append(json(entry.getValue()));
                z = false;
            }
            sb.append('}');
            return sb.toString();
        }
        if (obj instanceof Iterable) {
            StringBuilder sb2 = new StringBuilder("[");
            for (Object obj2 : (Iterable) obj) {
                if (!z) {
                    sb2.append(',');
                }
                sb2.append(json(obj2));
                z = false;
            }
            sb2.append(']');
            return sb2.toString();
        }
        return quote(String.valueOf(obj));
    }

    private static String quote(String str) {
        StringBuilder sb = new StringBuilder("\"");
        if (str.length() > 768) {
            throw new IllegalArgumentException("diagnostic string too large");
        }
        for (int i = 0; i < str.length(); i++) {
            char cCharAt = str.charAt(i);
            if (cCharAt == '\\' || cCharAt == '\"') {
                sb.append('\\');
                sb.append(cCharAt);
            } else if (cCharAt < ' ') {
                sb.append(String.format("\\u%04x", Integer.valueOf(cCharAt)));
            } else {
                sb.append(cCharAt);
            }
        }
        sb.append('\"');
        return sb.toString();
    }
}
