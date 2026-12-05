package dev.themekeep.guard;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import dev.themekeep.shared.RegistryProtocol;
import dev.themekeep.shared.ThemeSystemIdentity;

/* JADX INFO: loaded from: classes.dex */
public final class DiagnosticFault {
    public final int attempt;
    public final long elapsedNanos;
    public final Integer errno;
    public final String exceptionClass;
    public final String operation;
    public final String path;
    public final String reason;
    public final List<DiagnosticFault> related;
    public final String relation;
    public final String resource;
    public final String stage;

    /* JADX WARN: Code duplicated, block: B:39:0x00fb  */
    private DiagnosticFault(String str, String str2, Throwable th, int i, long j, String str3, String str4, int i2, IdentityHashMap<Throwable, Boolean> identityHashMap) {
        ArrayList arrayList;
        Throwable cause;
        this.stage = str;
        this.path = str2;
        this.attempt = i;
        this.elapsedNanos = Math.max(0L, j);
        this.relation = str3;
        this.exceptionClass = th == null ? "" : safeClass(th.getClass().getName());
        this.reason = safeReason(th);
        this.errno = errno(th);
        this.operation = operation(th);
        this.resource = resource(th, str4);
        ArrayList arrayList2 = new ArrayList();
        if (th != null) {
            identityHashMap.put(th, Boolean.TRUE);
        }
        if (th == null || i2 >= 2) {
            arrayList = arrayList2;
        } else {
            int i3 = 8;
            if (identityHashMap.size() < 8) {
                Throwable[] suppressed = null;
                try {
                    cause = th.getCause();
                } catch (Throwable unused) {
                    cause = null;
                }
                if (cause == null || identityHashMap.containsKey(cause)) {
                    arrayList = arrayList2;
                } else {
                    arrayList = arrayList2;
                    arrayList.add(new DiagnosticFault(str, str2, cause, i, j, "cause", this.resource, i2 + 1, identityHashMap));
                }
                try {
                    suppressed = th.getSuppressed();
                } catch (Throwable unused2) {
                }
                Throwable[] thArr = suppressed;
                if (thArr != null) {
                    int length = thArr.length;
                    int i4 = 0;
                    while (i4 < length) {
                        Throwable th2 = thArr[i4];
                        if (arrayList.size() >= 4 || identityHashMap.size() >= i3) {
                            break;
                        }
                        if (th2 != null && !identityHashMap.containsKey(th2)) {
                            arrayList.add(new DiagnosticFault(str, str2, th2, i, j, "suppressed", this.resource, i2 + 1, identityHashMap));
                        }
                        i4++;
                        length = length;
                        i3 = 8;
                    }
                }
            } else {
                arrayList = arrayList2;
            }
        }
        this.related = Collections.unmodifiableList(arrayList);
    }

    public static DiagnosticFault capture(String str, String str2, Throwable th, int i, long j) {
        return new DiagnosticFault(safeStage(str), safePath(str2), th, i, j, "self", "", 0, new IdentityHashMap());
    }

    private static String safeStage(String str) {
        if (str == null || str.length() > 40) {
            return "unknown";
        }
        for (int i = 0; i < str.length(); i++) {
            char cCharAt = str.charAt(i);
            if ((cCharAt < 'a' || cCharAt > 'z') && cCharAt != '_') {
                return "unknown";
            }
        }
        return str;
    }

    private static String safePath(String str) {
        try {
            return RegistryProtocol.permittedPath(str) ? str : "<redacted>";
        } catch (Throwable unused) {
            return "<redacted>";
        }
    }

    private static String safeClass(String str) {
        if (str.length() > 160) {
            return "<bounded-class>";
        }
        for (int i = 0; i < str.length(); i++) {
            char cCharAt = str.charAt(i);
            if ((cCharAt < 'a' || cCharAt > 'z') && ((cCharAt < 'A' || cCharAt > 'Z') && !((cCharAt >= '0' && cCharAt <= '9') || cCharAt == '_' || cCharAt == '.' || cCharAt == '$'))) {
                return "<invalid-class>";
            }
        }
        return str;
    }

    private static Integer errno(Throwable th) {
        int i;
        if (th == null) {
            return null;
        }
        try {
            Field field = th.getClass().getField("errno");
            if (field.getType() == Integer.TYPE && (i = field.getInt(th)) > 0 && i < 4096) {
                return Integer.valueOf(i);
            }
            return null;
        } catch (Throwable unused) {
            return null;
        }
    }

    private static String operation(Throwable th) {
        if (th == null) {
            return "";
        }
        Object objPublicField = publicField(th, "accessOperation");
        if (objPublicField instanceof String) {
            return safeOperation((String) objPublicField);
        }
        Object objPublicField2 = publicField(th, "functionName");
        return objPublicField2 instanceof String ? safeOperation((String) objPublicField2) : "";
    }

    private static Object publicField(Throwable th, String str) {
        if (th == null) {
            return null;
        }
        try {
            return th.getClass().getField(str).get(th);
        } catch (Throwable unused) {
            return null;
        }
    }

    private static String safeOperation(String str) {
        str.hashCode();
        switch (str) {
            case "digest_init":
            case "access":
            case "validate":
            case "openat":
            case "rename":
            case "readlink":
            case "unlink":
            case "open":
            case "read":
            case "stat":
            case "chmod":
            case "chown":
            case "close":
            case "fstat":
            case "fsync":
            case "lstat":
            case "mkdir":
            case "pread":
            case "write":
            case "canonical":
            case "decode_utf8":
                return str;
            default:
                return "";
        }
    }

    private static String resource(Throwable th, String str) {
        Object objPublicField = publicField(th, "resource");
        if (!(objPublicField instanceof String)) {
            return str;
        }
        String str2 = (String) objPublicField;
        str2.hashCode();
        switch (str2) {
            case ThemeSystemIdentity.CONFIG_DIR:
            case ThemeSystemIdentity.CONFIG_PATH:
            case ThemeSystemIdentity.REGISTRY_DIR:
            case ThemeSystemIdentity.REGISTRY_PATH:
            case "/system_ext/framework/miui-framework.jar":
            case "/system/framework/miui-framework.jar":
                return str2;
            default:
                return safePath(str2);
        }
    }

    private static String safeReason(Throwable th) {
        if (th == null) {
            return "UNSPECIFIED";
        }
        try {
            String message = th.getMessage();
            if (message == null) {
                return "EXCEPTION";
            }
            message.hashCode();
            switch (message) {
                case "registry replaced before read":
                    return "REGISTRY_REPLACED_BEFORE_READ";
                case "hash interrupted":
                    return "HASH_INTERRUPTED";
                case "journal tail read":
                    return "JOURNAL_TAIL_READ";
                case "untrusted directory":
                    return "UNTRUSTED_CONFIG_DIRECTORY";
                case "hash length bound":
                    return "HASH_LENGTH_BOUND";
                case "registry changed during read":
                    return "REGISTRY_CHANGED_DURING_READ";
                case "journal writer uid":
                    return "JOURNAL_WRITER_UID";
                case "untrusted registry directory":
                    return "UNTRUSTED_REGISTRY_DIRECTORY";
                case "untrusted config":
                    return "UNTRUSTED_CONFIG_FILE";
                case "journal file changed":
                    return "JOURNAL_FILE_CHANGED";
                case "journal write made no progress":
                    return "JOURNAL_WRITE_MADE_NO_PROGRESS";
                case "registry length bound":
                    return "REGISTRY_LENGTH_BOUND";
                case "untrusted registry parent":
                    return "UNTRUSTED_REGISTRY_PARENT";
                case "journal file alias":
                    return "JOURNAL_FILE_ALIAS";
                case "untrusted journal directory":
                    return "UNTRUSTED_JOURNAL_DIRECTORY";
                case "journal file bound":
                    return "JOURNAL_FILE_BOUND";
                case "journal path replaced":
                    return "JOURNAL_PATH_REPLACED";
                case "oversized config":
                    return "CONFIG_LENGTH_BOUND";
                case "framework changed":
                    return "FRAMEWORK_CHANGED";
                case "journal record bound":
                    return "JOURNAL_RECORD_BOUND";
                case "bounded hash stopped":
                    return "HASH_BOUND_OR_TIMEOUT_OR_INTERRUPTED";
                case "journal directory replaced":
                    return "JOURNAL_DIRECTORY_REPLACED";
                case "untrusted journal file":
                    return "UNTRUSTED_JOURNAL_FILE";
                case "config changed before read":
                    return "CONFIG_CHANGED_BEFORE_READ";
                case "untrusted registry file":
                    return "UNTRUSTED_REGISTRY_FILE";
                case "hash timeout":
                    return "HASH_TIMEOUT";
                case "framework identity":
                    return "FRAMEWORK_IDENTITY";
                case "config changed during read":
                    return "CONFIG_CHANGED_DURING_READ";
                case "registry bound":
                    return "REGISTRY_BOUND_OR_INTERRUPTED";
                case "journal file replaced":
                    return "JOURNAL_FILE_REPLACED";
                case "journal parent replaced":
                    return "JOURNAL_PARENT_REPLACED";
                case "registry interrupted":
                    return "REGISTRY_INTERRUPTED";
                case "untrusted theme manager package":
                    return "UNTRUSTED_THEME_MANAGER_PACKAGE";
                case "missing context for theme manager resolution":
                    return "MISSING_THEME_MANAGER_CONTEXT";
                case "journal requires one JSON object line":
                    return "JOURNAL_REQUIRES_ONE_JSON_OBJECT_LINE";
                default:
                    return "EXCEPTION";
            }
        } catch (Throwable unused) {
            return "EXCEPTION";
        }
    }
}
