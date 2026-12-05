package dev.themekeep.bridge;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import dev.themekeep.shared.RegistryProtocol;

/** Validates incoming local theme candidates and component registration targets. */
public final class BridgePolicy {

    public static final class Component {
        public final String code;
        public final String id;
        public final String path;
        public final String target;

        public Component(String str, String str2, String str3, String str4) {
            this.code = str;
            this.id = str2;
            this.path = str3;
            this.target = str4;
        }

        public String fingerprint() {
            return this.code + "\n" + this.id + "\n" + this.path + "\n" + this.target;
        }
    }

    public static final class Candidate {
        public final String code;
        public final List<Component> components;
        public final String hash;
        public final String id;
        public final boolean f0local;
        public final String metadata;
        public final String rootPath;

        public Candidate(String str, String str2, String str3, String str4, String str5, boolean z, List<Component> list) {
            this.id = str;
            this.hash = str2;
            this.code = str3;
            this.rootPath = str4;
            this.metadata = str5;
            this.f0local = z;
            this.components = list == null ? null : Collections.unmodifiableList(new ArrayList(list));
        }

        public boolean bundle() {
            return "theme".equals(this.code);
        }
    }

    public static boolean validCode(String str) {
        return str != null && str.length() <= 128 && str.matches("[A-Za-z0-9_][A-Za-z0-9_.-]*");
    }

    public static boolean validId(String str) {
        return str != null && str.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    }

    public static boolean supportedComponent(String str, String str2) {
        if (validCode(str) && !"theme".equals(str) && str2 != null) {
            if (str.equals("bootanimation")) {
                return RegistryProtocol.BOOT_ANIMATION_PATH.equals(str2);
            }
            if (!RegistryProtocol.BOOT_ANIMATION_PATH.equals(str2) && !str.equals("fonts") && !str.equals("fonts_fallback") && !str.equals("bootaudio") && !str.equals("spwallpaper") && !str.equals("splockscreen") && !str.equals("spaod") && !str.matches(".*_v[0-9]+")) {
                if (RegistryProtocol.stockWhitelisted(str2)) {
                    if (str.equals("wallpaper")) {
                        return str2.equals("/data/system/theme/wallpaper");
                    }
                    if (str.equals("lockscreen")) {
                        return str2.equals("/data/system/theme/lock_wallpaper");
                    }
                    if (str.equals("ringtone") || str.equals("notification") || str.equals("alarm")) {
                        return str2.matches("/data/system/theme/ringtones/[A-Za-z0-9_-]+\\.mp3");
                    }
                    return false;
                }
                return RegistryProtocol.permittedPath(str2);
            }
        }
        return false;
    }

    public static boolean matches(Candidate candidate) {
        return matches(candidate, BridgeManifest.contentRoot());
    }

    public static boolean matches(Candidate candidate, String contentRoot) {
        if (contentRoot == null || contentRoot.isEmpty()) {
            return false;
        }
        if (candidate != null && candidate.f0local && validId(candidate.id) && validCode(candidate.code) && candidate.metadata != null && candidate.metadata.length() <= 65536 && candidate.hash != null && candidate.hash.length() <= 128 && ((candidate.hash.isEmpty() || candidate.hash.matches("[0-9a-fA-F]+")) && candidate.rootPath != null)) {
            if (candidate.rootPath.equals(contentRoot + candidate.code + "/" + candidate.id + ".mrc") && candidate.components != null && !candidate.components.isEmpty() && candidate.components.size() <= 256) {
                if (!candidate.bundle() && candidate.components.size() != 1) {
                    return false;
                }
                HashSet hashSet = new HashSet();
                HashSet hashSet2 = new HashSet();
                for (Component component : candidate.components) {
                    if (component != null && component.path != null && validId(component.id) && supportedComponent(component.code, component.target) && hashSet.add(component.code) && hashSet2.add(component.path)) {
                        if (component.path.equals(contentRoot + component.code + "/" + component.id + ".mrc") && (candidate.bundle() || (candidate.code.equals(component.code) && candidate.id.equals(component.id) && candidate.rootPath.equals(component.path)))) {
                            continue;
                        }
                    }
                    return false;
                }
                return true;
            }
        }
        return false;
    }

    public static List<String> registrationTargets(Candidate candidate, Component component) {
        if (candidate.bundle() && "clock_2x4".equals(component.code) && "/data/system/theme/clock_2x4".equals(component.target)) {
            Iterator<Component> it = candidate.components.iterator();
            while (it.hasNext()) {
                if ("clock_3x4".equals(it.next().code)) {
                    return Collections.singletonList(component.target);
                }
            }
            ArrayList arrayList = new ArrayList();
            arrayList.add(component.target);
            arrayList.add("/data/system/theme/clock_3x4");
            return Collections.unmodifiableList(arrayList);
        }
        return Collections.singletonList(component.target);
    }

    public static boolean same(Candidate candidate, Candidate candidate2) {
        return same(candidate, candidate2, BridgeManifest.contentRoot());
    }

    public static boolean same(Candidate candidate, Candidate candidate2, String contentRoot) {
        if (!matches(candidate, contentRoot) || !matches(candidate2, contentRoot) || !candidate.id.equals(candidate2.id) || !candidate.hash.equals(candidate2.hash) || !candidate.code.equals(candidate2.code) || !candidate.rootPath.equals(candidate2.rootPath) || !candidate.metadata.equals(candidate2.metadata) || candidate.components.size() != candidate2.components.size()) {
            return false;
        }
        HashSet hashSet = new HashSet();
        HashSet hashSet2 = new HashSet();
        Iterator<Component> it = candidate.components.iterator();
        while (it.hasNext()) {
            hashSet.add(it.next().fingerprint());
        }
        Iterator<Component> it2 = candidate2.components.iterator();
        while (it2.hasNext()) {
            hashSet2.add(it2.next().fingerprint());
        }
        return hashSet.equals(hashSet2);
    }
}
