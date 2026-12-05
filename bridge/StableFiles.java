package dev.themekeep.bridge;

import android.os.SystemClock;
import android.system.Os;
import android.system.StructStat;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import dev.themekeep.shared.RegistryProtocol;
import dev.themekeep.shared.ThemeSystemIdentity;

/** Performs TOCTOU-safe hashing and ownership checks on local theme packages. */
public final class StableFiles {

    public static final class Verified {
        public final BridgePolicy.Candidate candidate;
        public final List<RegistryProtocol.Entry> entries;
        private final StructStat rootStamp;
        private final List<StructStat> stamps;

        Verified(BridgePolicy.Candidate candidate, List<RegistryProtocol.Entry> list, List<StructStat> list2, StructStat structStat) {
            this.candidate = candidate;
            this.entries = list;
            this.stamps = list2;
            this.rootStamp = structStat;
        }

        public boolean stillStable() throws Exception {
            for (int i = 0; i < this.candidate.components.size(); i++) {
                String str = this.candidate.components.get(i).path;
                if (!StableFiles.canonical(str) || !StableFiles.same(this.stamps.get(i), Os.lstat(str))) {
                    return false;
                }
            }
            return StableFiles.canonical(this.candidate.rootPath) && StableFiles.same(this.rootStamp, Os.lstat(this.candidate.rootPath));
        }
    }

    public Verified verify(BridgePolicy.Candidate candidate, int ownerUid) throws Exception {
        if (ownerUid <= 0 || !BridgePolicy.matches(candidate)) {
            throw new IOException("invalid candidate");
        }
        long deadlineMs = SystemClock.elapsedRealtime() + 60000L;
        StructStat rootStat = Os.lstat(candidate.rootPath);
        if (!canonical(candidate.rootPath)
                || !regular(rootStat)
                || rootStat.st_uid != ownerUid
                || (candidate.bundle() && rootStat.st_size != 0)) {
            throw new IOException("root identity");
        }
        ArrayList<StructStat> componentStats = new ArrayList<>();
        long totalBytes = 0L;
        for (BridgePolicy.Component component : candidate.components) {
            if (!canonical(component.path)) {
                throw new IOException("source canonical");
            }
            StructStat st = Os.lstat(component.path);
            if (!regular(st) || st.st_uid != ownerUid || st.st_size <= 0 || st.st_size > RegistryProtocol.MAX_FILE_BYTES) {
                throw new IOException("source identity");
            }
            totalBytes += st.st_size;
            if (totalBytes > RegistryProtocol.MAX_INCOMING_BYTES) {
                throw new IOException("source total limit");
            }
            componentStats.add(st);
        }
        ArrayList<RegistryProtocol.Entry> entries = new ArrayList<>();
        for (int i = 0; i < candidate.components.size(); i++) {
            BridgePolicy.Component component = candidate.components.get(i);
            StructStat st = componentStats.get(i);
            String sha256 = hash(component.path, st, deadlineMs);
            for (String target : BridgePolicy.registrationTargets(candidate, component)) {
                if (!RegistryProtocol.stockWhitelisted(target)) {
                    entries.add(new RegistryProtocol.Entry(target, st.st_size, sha256));
                }
            }
        }
        RegistryProtocol.validateIncoming(entries);
        Verified verified = new Verified(candidate, entries, componentStats, rootStat);
        if (verified.stillStable()) {
            return verified;
        }
        throw new IOException("source set changed");
    }

    public static String hash(String path, StructStat st, long deadlineMs) throws Exception {
        return ThemeSystemIdentity.hashFileBounded(path, st, deadlineMs, true);
    }

    public static boolean canonical(String path) throws IOException {
        return ThemeSystemIdentity.canonical(path);
    }

    public static boolean regular(StructStat st) {
        return ThemeSystemIdentity.isRegularFile(st);
    }

    public static boolean same(StructStat a, StructStat b) {
        return ThemeSystemIdentity.sameStat(a, b);
    }
}
