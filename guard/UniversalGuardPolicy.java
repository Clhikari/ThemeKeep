package dev.themekeep.guard;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import dev.themekeep.shared.RegistryProtocol;

/* JADX INFO: loaded from: classes.dex */
public final class UniversalGuardPolicy {
    private final RegistryProtocol.Environment environment;
    private final Files files;

    public interface Files extends GuardPolicy.FileAccess {
        int expectedWriterUid() throws Exception;

        Snapshot readRegistry() throws Exception;

        Digest stableDigest(String str, List<Long> list) throws Exception;
    }

    public static final class Snapshot {
        public final String identity;
        public final String raw;

        public Snapshot(String str, String str2) {
            this.raw = str;
            this.identity = str2;
        }
    }

    public static final class Digest {
        public final String sha256;
        public final long size;

        public Digest(long j, String str) {
            this.size = j;
            this.sha256 = str;
        }
    }

    public static final class Result {
        public final GuardPolicy.Decision decision;
        public final boolean dynamic;
        public final List<DiagnosticFault> faults;
        public final GuardPolicy.Decision registryProblem;

        Result(GuardPolicy.Decision decision, boolean z) {
            this(decision, z, null, Collections.emptyList());
        }

        Result(GuardPolicy.Decision decision, boolean z, GuardPolicy.Decision decision2, List<DiagnosticFault> list) {
            this.decision = decision;
            this.dynamic = z;
            this.registryProblem = decision2;
            this.faults = Collections.unmodifiableList(new ArrayList(list));
        }
    }

    public UniversalGuardPolicy(Files files, RegistryProtocol.Environment environment) {
        if (files == null || environment == null) {
            throw new IllegalArgumentException("null dependency");
        }
        this.files = files;
        this.environment = environment;
    }

    private Result result(GuardPolicy.Decision decision) {
        return new Result(decision, false);
    }

    private Result result(GuardPolicy.Decision decision, List<DiagnosticFault> list) {
        return new Result(decision, false, null, list);
    }

    /* JADX WARN: Code duplicated, block: B:120:0x01dc  */
    /* JADX WARN: Code duplicated, block: B:123:0x01ee A[LOOP:0: B:17:0x003d->B:123:0x01ee, LOOP_END] */
    /* JADX WARN: Code duplicated, block: B:161:0x01fd A[SYNTHETIC] */
    /* JADX WARN: Code duplicated, block: B:162:0x01fd A[SYNTHETIC] */
    public Result decide(String str, String str2) throws Exception {
        GuardPolicy.Decision decision;
        Snapshot registry;
        RegistryProtocol.Document document;
        Snapshot snapshot;
        Exception exc;
        if (!GuardPolicy.RIGHTS_ROOT.equals(str2) && !"/data/system/theme/rights/".equals(str2)) {
            return result(GuardPolicy.Decision.WRONG_RIGHTS);
        }
        if (!RegistryProtocol.permittedPath(str)) {
            return result(GuardPolicy.Decision.BAD_PATH);
        }
        if (RegistryProtocol.stockWhitelisted(str)) {
            return result(GuardPolicy.Decision.NOT_LISTED);
        }
        ArrayList arrayList = new ArrayList();
        int i = 0;
        while (i < 2) {
            long jNanoTime = System.nanoTime();
            try {
                String trustedConfig = this.files.readTrustedConfig();
                if (trustedConfig == null) {
                    return result(GuardPolicy.Decision.INACTIVE, arrayList);
                }
                long jNanoTime2 = System.nanoTime();
                try {
                    GuardPolicy.Control control = GuardPolicy.parseControl(trustedConfig);
                    if (!control.enabled) {
                        return result(GuardPolicy.Decision.INACTIVE, arrayList);
                    }
                    GuardPolicy.Decision decision2 = GuardPolicy.Decision.NOT_LISTED;
                    int writerUid = -1;
                    long jNanoTime3 = System.nanoTime();
                    try {
                        registry = this.files.readRegistry();
                        if (registry != null) {
                            writerUid = this.files.expectedWriterUid();
                        }
                        decision = null;
                    } catch (Exception e) {
                        fault(arrayList, "registry", str, e, i, jNanoTime3);
                        decision2 = GuardPolicy.Decision.IO_ERROR;
                        decision = decision2;
                        registry = null;
                    }
                    long jNanoTime4 = System.nanoTime();
                    if (registry != null) {
                        try {
                            document = RegistryProtocol.parse(registry.raw, this.environment, writerUid);
                        } catch (Exception e2) {
                            fault(arrayList, "registry_parse", str, e2, i, jNanoTime4);
                            decision2 = GuardPolicy.Decision.INVALID_CONFIG;
                            decision = decision2;
                            document = null;
                        }
                    } else {
                        document = null;
                    }
                    ArrayList<RegistryProtocol.Entry> arrayList2 = new ArrayList();
                    ArrayList<RegistryProtocol.Entry> arrayList3 = new ArrayList();
                    for (RegistryProtocol.Entry entry : control.entries) {
                        if (str.equals(entry.path)) {
                            arrayList2.add(entry);
                        }
                    }
                    if (document != null && document.enabled) {
                        for (RegistryProtocol.Entry entry2 : document.entries) {
                            if (str.equals(entry2.path)) {
                                arrayList3.add(entry2);
                            }
                        }
                    }
                    ArrayList arrayList4 = new ArrayList();
                    for (RegistryProtocol.Entry entry3 : arrayList2) {
                        int i2 = i;
                        if (!arrayList4.contains(Long.valueOf(entry3.size))) {
                            arrayList4.add(Long.valueOf(entry3.size));
                        }
                        i = i2;
                    }
                    int i3 = i;
                    for (RegistryProtocol.Entry entry4 : arrayList3) {
                        if (!arrayList4.contains(Long.valueOf(entry4.size))) {
                            arrayList4.add(Long.valueOf(entry4.size));
                        }
                    }
                    if (arrayList4.isEmpty()) {
                        snapshot = registry;
                    } else {
                        snapshot = registry;
                        long jNanoTime5 = System.nanoTime();
                        try {
                            Digest digestStableDigest = this.files.stableDigest(str, arrayList4);
                            if (digestStableDigest != null) {
                                for (RegistryProtocol.Entry entry5 : arrayList3) {
                                    if (entry5.size == digestStableDigest.size && entry5.sha256.equals(digestStableDigest.sha256)) {
                                        return new Result(GuardPolicy.Decision.MATCH, true, null, arrayList);
                                    }
                                }
                                for (RegistryProtocol.Entry entry6 : arrayList2) {
                                    if (entry6.size == digestStableDigest.size && entry6.sha256.equals(digestStableDigest.sha256)) {
                                        return new Result(GuardPolicy.Decision.MATCH, false, decision, arrayList);
                                    }
                                }
                            }
                            decision2 = GuardPolicy.Decision.HASH_MISMATCH;
                        } catch (Exception e3) {
                            fault(arrayList, "digest", str, e3, i3, jNanoTime5);
                            decision2 = GuardPolicy.Decision.IO_ERROR;
                        }
                    }
                    GuardPolicy.Decision decision4 = decision2;
                    if (i3 == 0) {
                        long jNanoTime7 = System.nanoTime();
                        try {
                            if (!same(snapshot, this.files.readRegistry())) {
                                i = i3 + 1;
                                continue;
                            }
                        } catch (Exception e4) {
                            fault(arrayList, "registry_recheck", str, e4, i3, jNanoTime7);
                        }
                    }
                    return result(decision4, arrayList);
                } catch (Exception e9) {
                    fault(arrayList, "config_parse", str, e9, i, jNanoTime2);
                    return result(GuardPolicy.Decision.INVALID_CONFIG, arrayList);
                }
            } catch (Exception e10) {
                fault(arrayList, "config", str, e10, i, jNanoTime);
                return result(GuardPolicy.Decision.IO_ERROR, arrayList);
            }
        }
        return result(GuardPolicy.Decision.HASH_MISMATCH, arrayList);
    }

    private static void fault(List<DiagnosticFault> list, String str, String str2, Exception exc, int i, long j) {
        try {
            list.add(DiagnosticFault.capture(str, str2, exc, i + 1, System.nanoTime() - j));
        } catch (Throwable unused) {
        }
    }

    private static boolean same(Snapshot snapshot, Snapshot snapshot2) {
        return snapshot == snapshot2 || (snapshot != null && snapshot2 != null && snapshot.identity.equals(snapshot2.identity) && snapshot.raw.equals(snapshot2.raw));
    }
}
