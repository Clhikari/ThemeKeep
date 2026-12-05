import android.system.Os;
import android.system.StructStat;
import dev.themekeep.app.GuardStoreManager;
import dev.themekeep.app.RootStoreFiles;
import dev.themekeep.guard.GuardPolicy;
import dev.themekeep.shared.RegistryProtocol;
import dev.themekeep.shared.ThemeSystemIdentity;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.UUID;

public final class RootStoreFilesTest {
    private static final int OWNER_UID = 10311;
    private static final int PROFILE_UID = 1010311;
    private static final String DIGEST = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final RegistryProtocol.Environment ENV =
            new RegistryProtocol.Environment("test_device", 35, "test_build", DIGEST);
    private static final byte[] SYSTEM_LABEL = bytes("u:object_r:system_data_file:s0\0");
    private static final byte[] THEME_LABEL = bytes("u:object_r:theme_data_file:s0\0");

    public static void run(Path sandbox) throws Exception {
        int previousUid = Os.currentUid;
        int previousEuid = Os.currentEuid;
        try {
            Os.currentUid = Os.currentEuid = 0;
            testRepair(sandbox.resolve("root-store-repair"));
            testInvalidRegistryNode(sandbox.resolve("root-store-invalid-node"));
            testMigration(sandbox.resolve("root-store-migration"));
            testPriorSharedDirectory(sandbox.resolve("root-store-secondary-first"), PROFILE_UID, false);
            testPriorSharedDirectory(sandbox.resolve("root-store-owner-first"), OWNER_UID, false);
            testPriorSharedDirectory(sandbox.resolve("root-store-profile-collision"), OWNER_UID, true);
        } finally {
            Os.currentUid = previousUid;
            Os.currentEuid = previousEuid;
        }
    }

    private static void testInvalidRegistryNode(Path sandbox) throws Exception {
        setup(sandbox);
        RootStoreFiles.apply(OWNER_UID, ENV, "enabled");
        String configPath = ThemeSystemIdentity.CONFIG_PATH;
        String originalConfig = read(configPath);
        String registryPath = ThemeSystemIdentity.REGISTRY_PATH;
        Os.putDir(registryPath, OWNER_UID, OWNER_UID, 0700);
        long directoryInode = Os.lstat(registryPath).st_ino;
        boolean failed = false;
        try {
            RootStoreFiles.apply(OWNER_UID, ENV, "enabled");
        } catch (Exception expected) {
            failed = true;
        }
        check(failed && originalConfig.equals(read(configPath)), "unexpected directory preserves existing control");

        failed = false;
        try {
            RootStoreFiles.apply(OWNER_UID, null, "disabled");
        } catch (Exception expected) {
            failed = true;
        }
        check(failed && !GuardPolicy.parseControl(read(configPath)).enabled,
                "OFF is honored and the directory repair failure is still reported");
        checkMode(configPath, 0, 1000, 0640);
        check(directoryInode == Os.lstat(registryPath).st_ino, "unexpected directory identity preserved");
        checkMode(registryPath, OWNER_UID, OWNER_UID, 0700);
    }

    private static void setup(Path directory) throws Exception {
        Files.createDirectories(directory);
        Os.reset(directory);
        Os.putDir("/data", 1000, 1000, 0771);
        Os.putDir("/data/system", 1000, 1000, 0775);
        Os.setxattr("/data/system", "security.selinux", SYSTEM_LABEL, 0);
        Os.putDir("/data/system/theme", 1000, 1000, 0755);
        Os.setxattr("/data/system/theme", "security.selinux", THEME_LABEL, 0);
    }

    private static void testRepair(Path sandbox) throws Exception {
        setup(sandbox);
        RootStoreFiles.apply(OWNER_UID, ENV, "enabled");
        String configPath = ThemeSystemIdentity.CONFIG_PATH;
        check(GuardPolicy.parseControl(read(configPath)).enabled, "fresh control enabled");
        checkMode(configPath, 0, 1000, 0440);

        String archive = ThemeSystemIdentity.DIAGNOSTICS_DIR + "/events.2.jsonl";
        Os.putFile(archive, bytes("{}\n"), 0, 0, 0644);
        RootStoreFiles.apply(PROFILE_UID, ENV, "disabled");
        checkMode(archive, 1000, 1000, 0600);
        check("{}\n".equals(read(archive)), "archive data preserved");
        checkMode(ThemeSystemIdentity.registryDirForUid(OWNER_UID), OWNER_UID, OWNER_UID, 0755);
        checkMode(ThemeSystemIdentity.registryDirForUid(PROFILE_UID), PROFILE_UID, PROFILE_UID, 0755);
        check(Arrays.equals(THEME_LABEL,
                Os.getxattr(ThemeSystemIdentity.registryDirForUid(PROFILE_UID), "security.selinux")),
                "profile registry has theme label");
        check(!GuardPolicy.parseControl(read(configPath)).enabled, "control disabled");
        checkMode(configPath, 0, 1000, 0640);

        String valid = GuardStoreManager.buildAllowlistJson(null, true, DIGEST, ENV.device, ENV.sdk, ENV.incremental);
        String malformed = valid.substring(0, valid.lastIndexOf('}'));
        Os.putFile(configPath, bytes(malformed), 0, 1000, 0640);
        boolean rejected = false;
        try {
            RootStoreFiles.apply(OWNER_UID, ENV, "enabled");
        } catch (Exception expected) {
            rejected = true;
        }
        check(rejected && malformed.equals(read(configPath)), "corrupt current config survives repair");
    }

    private static void testMigration(Path sandbox) throws Exception {
        setup(sandbox);
        String oldStore = ThemeSystemIdentity.LEGACY_CONFIG_DIR;
        String oldRegistry = ThemeSystemIdentity.LEGACY_REGISTRY_PATH;
        Os.putDir(oldStore, 0, 1000, 0755);
        Os.putDir(oldStore + "/registrations", OWNER_UID, OWNER_UID, 0755);
        String legacy = GuardStoreManager.buildAllowlistJson(null, false, DIGEST, ENV.device, ENV.sdk, ENV.incremental);
        Os.putFile(ThemeSystemIdentity.LEGACY_CONFIG_PATH, bytes(legacy), 0, 1000, 0640);
        Os.putFile(oldRegistry, bytes("{"), OWNER_UID, OWNER_UID, 0644);
        boolean rejected = false;
        try {
            RootStoreFiles.apply(OWNER_UID, ENV, "migrate");
        } catch (Exception expected) {
            rejected = true;
        }
        check(rejected, "partial legacy JSON rejected");
        check(!Files.exists(Os.toRealPath(ThemeSystemIdentity.REGISTRY_PATH)),
                "failed migration leaves the final filename available for retry");

        RegistryProtocol.Entry entry = new RegistryProtocol.Entry("/data/system/theme/icons", 4, DIGEST);
        String raw = RegistryProtocol.serialize(new RegistryProtocol.Document(true, UUID.randomUUID().toString(),
                Collections.singletonList(entry)), ENV, OWNER_UID);
        Os.putFile(oldRegistry, bytes(raw), OWNER_UID, OWNER_UID, 0644);
        RootStoreFiles.apply(OWNER_UID, ENV, "migrate");
        String registryPath = ThemeSystemIdentity.REGISTRY_PATH;
        RegistryProtocol.Document migrated = RegistryProtocol.parse(read(registryPath), ENV, OWNER_UID);
        check(migrated.entries.size() == 1 && entry.key().equals(migrated.entries.get(0).key()),
                "retry migrates valid legacy registry");
        checkMode(registryPath, OWNER_UID, OWNER_UID, 0644);
        check(!GuardPolicy.parseControl(read(ThemeSystemIdentity.CONFIG_PATH)).enabled,
                "migration preserves disabled legacy control");

        // Older versions copied as Root before changing ownership of the destination.
        byte[] partial = Arrays.copyOf(bytes(raw), 16);
        Os.putFile(registryPath, partial, 0, 0, 0600);
        RootStoreFiles.apply(OWNER_UID, ENV, "enabled");
        check(raw.equals(read(registryPath)), "retry replaces an interrupted root-owned migration");
        checkMode(registryPath, OWNER_UID, OWNER_UID, 0644);

        Os.putFile(registryPath, bytes(raw), 0, 0, 0600);
        String lockPath = ThemeSystemIdentity.REGISTRY_DIR + "/.publish.lock";
        Os.putFile(lockPath, new byte[0], 0, 0, 0600);
        RootStoreFiles.apply(OWNER_UID, ENV, "enabled");
        check(raw.equals(read(registryPath)), "completed root-owned copy preserved");
        checkMode(registryPath, OWNER_UID, OWNER_UID, 0644);
        checkMode(lockPath, OWNER_UID, OWNER_UID, 0600);

        String existing = RegistryProtocol.serialize(new RegistryProtocol.Document(true,
                UUID.randomUUID().toString(), Collections.emptyList()), ENV, OWNER_UID);
        Os.putFile(registryPath, bytes(existing), OWNER_UID, OWNER_UID, 0644);
        Os.putFile(oldRegistry, bytes("{broken old registry"), OWNER_UID, OWNER_UID, 0644);
        RootStoreFiles.apply(OWNER_UID, ENV, "disabled");
        RootStoreFiles.apply(OWNER_UID, ENV, "enabled");
        check(existing.equals(read(registryPath)) && GuardPolicy.parseControl(read(ThemeSystemIdentity.CONFIG_PATH)).enabled,
                "corrupt legacy data does not block toggles or replace a valid current registry");
    }

    private static void testPriorSharedDirectory(Path sandbox, int firstUid, boolean collision) throws Exception {
        setup(sandbox);
        String root = ThemeSystemIdentity.CONFIG_DIR;
        String sharedDir = ThemeSystemIdentity.REGISTRY_DIR;
        String profileDir = ThemeSystemIdentity.registryDirForUid(PROFILE_UID);
        Os.putDir(root, 0, 1000, 0755);
        // A secondary-user repair in an old version could assign the global directory to user 10.
        Os.putDir(sharedDir, PROFILE_UID, PROFILE_UID, 0755);
        String retired = emptyRegistry(PROFILE_UID);
        Os.putFile(sharedDir + "/registry.json", bytes(retired), PROFILE_UID, PROFILE_UID, 0644);
        String established = emptyRegistry(PROFILE_UID);
        if (collision) {
            Os.putDir(profileDir, PROFILE_UID, PROFILE_UID, 0755);
            Os.putFile(profileDir + "/registry.json", bytes(established), PROFILE_UID, PROFILE_UID, 0644);
        }
        RootStoreFiles.apply(firstUid, ENV, "enabled");
        RootStoreFiles.apply(firstUid == OWNER_UID ? PROFILE_UID : OWNER_UID, ENV, "enabled");
        checkMode(sharedDir, OWNER_UID, OWNER_UID, 0755);
        checkMode(profileDir, PROFILE_UID, PROFILE_UID, 0755);
        check((collision ? established : retired).equals(read(profileDir + "/registry.json")),
                "profile keeps its registry after shared directory migration");
        if (collision) {
            boolean found = false;
            try (java.util.stream.Stream<Path> tree = Files.walk(Os.toRealPath(root))) {
                for (Path path : (Iterable<Path>) tree.filter(Files::isRegularFile)::iterator) {
                    if (Arrays.equals(Files.readAllBytes(path), bytes(retired))) {
                        found = true;
                        break;
                    }
                }
            }
            check(found, "collision preserves previous shared registry separately");
        }
    }

    private static String emptyRegistry(int uid) throws Exception {
        return RegistryProtocol.serialize(new RegistryProtocol.Document(true, UUID.randomUUID().toString(),
                Collections.emptyList()), ENV, uid);
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static String read(String path) throws Exception {
        return new String(Files.readAllBytes(Os.toRealPath(path)), StandardCharsets.UTF_8);
    }

    private static void checkMode(String path, int uid, int gid, int mode) throws Exception {
        StructStat stat = Os.lstat(path);
        check(stat.st_uid == uid && stat.st_gid == gid && (stat.st_mode & 07777) == mode,
                "expected ownership and mode at " + path);
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
