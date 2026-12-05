import android.os.Process;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import dev.themekeep.app.GuardStoreManager;
import dev.themekeep.bridge.BridgeManifest;
import dev.themekeep.bridge.BridgePolicy;
import dev.themekeep.bridge.RegistryPublisher;
import dev.themekeep.bridge.StableFiles;
import dev.themekeep.shared.RegistryProtocol;
import dev.themekeep.shared.ThemeSystemIdentity;
import java.io.FileOutputStream;
import java.io.FileDescriptor;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;

final class GateTests {
    private static final int OWNER_UID = 10311;
    private static final int SECONDARY_UID = 1010311;
    private static final String RESOURCE_ID = "12345678-1234-1234-1234-123456789abc";
    private static final String FW_SHA = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final RegistryProtocol.Environment ENV =
            new RegistryProtocol.Environment("test", 35, "test-build", FW_SHA);

    static void run(Path sandbox) throws Exception {
        Os.reset(sandbox.resolve("gate-tests"));
        Os.putDir(ThemeSystemIdentity.CONFIG_DIR, 0, 1000, 0755);
        String lockPath = ThemeSystemIdentity.CONFIG_DIR + "/.control.lock";
        Os.putFile(lockPath, new byte[0], 0, 1000, 0644);
        Os.putDir(ThemeSystemIdentity.REGISTRY_DIR, OWNER_UID, OWNER_UID, 0755);

        RegistryPublisher owner = new RegistryPublisher(ENV, OWNER_UID);
        StableFiles.Verified ownerFile = verifiedFile(OWNER_UID);
        requireRefusal(owner, ownerFile, "missing control");
        writeControl(false, 0, 1000, 0640);
        requireRefusal(owner, ownerFile, "disabled control");
        writeControl(true, 0, 1000, 0640);
        requireRefusal(owner, ownerFile, "legacy control without explicit bridge approval");
        writeControl(true, OWNER_UID, 1000, 0440);
        requireRefusal(owner, ownerFile, "unexpected control owner");
        writeControl(true, 0, OWNER_UID, 0440);
        requireRefusal(owner, ownerFile, "unexpected control group");
        Path ownerRegistry = Os.toRealPath(ThemeSystemIdentity.REGISTRY_PATH);
        require(!Files.exists(ownerRegistry), "refused publications created a registry");

        writeControl(true, 0, 1000, 0440);
        require(owner.publish(ownerFile) == 1, "enabled control should allow owner publication");
        byte[] ownerBytes = Files.readAllBytes(ownerRegistry);
        FileDescriptor adminFd = Os.open(lockPath, OsConstants.O_RDWR | OsConstants.O_NOFOLLOW, 0);
        try (FileOutputStream admin = new FileOutputStream(adminFd);
                FileLock lock = admin.getChannel().tryLock()) {
            require(lock != null, "setup should acquire an exclusive control lock");
            requireRefusal(owner, ownerFile, "concurrent setup");
            require(Arrays.equals(ownerBytes, Files.readAllBytes(ownerRegistry)), "publish raced with setup");
        } finally {
            Os.close(adminFd);
        }
        writeControl(false, 0, 1000, 0640);
        requireRefusal(owner, ownerFile, "switch turned off after successful publication");
        require(Arrays.equals(ownerBytes, Files.readAllBytes(ownerRegistry)), "disabled publish rewrote registry");

        String secondaryDirectory = ThemeSystemIdentity.CONFIG_DIR + "/registrations-10";
        Os.putDir(secondaryDirectory, SECONDARY_UID, SECONDARY_UID, 0755);
        RegistryPublisher secondary = new RegistryPublisher(ENV, SECONDARY_UID);
        StableFiles.Verified secondaryFile = verifiedFile(SECONDARY_UID);
        requireRefusal(secondary, secondaryFile, "disabled switch for secondary profile");
        writeControl(true, 0, 1000, 0440);
        require(secondary.publish(secondaryFile) == 1, "secondary profile publication failed");
        byte[] secondaryBytes = Files.readAllBytes(Os.toRealPath(secondaryDirectory + "/registry.json"));
        RegistryProtocol.Document secondaryDoc =
                RegistryProtocol.parse(new String(secondaryBytes, StandardCharsets.UTF_8), ENV, SECONDARY_UID);
        require(secondaryDoc.entries.size() == 1, "secondary document should belong to its own publisher");
        require(Arrays.equals(ownerBytes, Files.readAllBytes(ownerRegistry)), "secondary publish rewrote owner registry");
    }

    private static StableFiles.Verified verifiedFile(int uid) throws Exception {
        Process.uid = uid;
        Os.currentUid = uid;
        Os.currentEuid = uid;
        String path = BridgeManifest.contentRoot() + "icons/" + RESOURCE_ID + ".mrc";
        Os.putFile(path, Integer.toString(uid).getBytes(StandardCharsets.UTF_8), uid, uid, 0644);
        BridgePolicy.Component component = new BridgePolicy.Component("icons", RESOURCE_ID, path, "/data/system/theme/icons");
        BridgePolicy.Candidate candidate = new BridgePolicy.Candidate(RESOURCE_ID, "", "icons", path, "", true,
                Collections.singletonList(component));
        return new StableFiles().verify(candidate, uid);
    }

    private static void writeControl(boolean enabled, int uid, int gid, int mode) throws Exception {
        String control = GuardStoreManager.buildAllowlistJson(null, enabled, FW_SHA, ENV.device, ENV.sdk, ENV.incremental);
        Os.putFile(ThemeSystemIdentity.CONFIG_PATH, control.getBytes(StandardCharsets.UTF_8), uid, gid, mode);
    }

    private static void requireRefusal(RegistryPublisher publisher, StableFiles.Verified file, String scenario)
            throws Exception {
        try {
            publisher.publish(file);
        } catch (IOException | ErrnoException | OverlappingFileLockException expected) {
            return;
        }
        throw new AssertionError("Allowed publication with " + scenario);
    }

    private static void require(boolean passed, String message) {
        if (!passed) {
            throw new AssertionError(message);
        }
    }
}
