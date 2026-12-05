package dev.themekeep.app;

import dev.themekeep.shared.RegistryProtocol;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class RootShellTests {
    private static final String START = "===REGISTRY===\n";
    private static final String END = "===EVENTS_READY===\n本次开机\n===END===\n";
    private static final String HASH = repeat('a', 64);
    private static final int UID = 10311;
    private static final RegistryProtocol.Environment ENV =
            new RegistryProtocol.Environment("device", 35, "build", HASH);

    private static String repeat(char c, int length) {
        char[] chars = new char[length];
        Arrays.fill(chars, c);
        return new String(chars);
    }

    private static void emitSnapshot() throws Exception {
        List<RegistryProtocol.Entry> entries = new ArrayList<>();
        String prefix = RegistryProtocol.ROOT + repeat('x', 210) + "/" + repeat('y', 210);
        for (int i = 0; i < RegistryProtocol.MAX_ENTRIES; i++) {
            entries.add(new RegistryProtocol.Entry(prefix + "/" + i, 1L, HASH));
        }
        RegistryProtocol.Document document = new RegistryProtocol.Document(
                true, "00000000-0000-0000-0000-000000000001", entries);
        String json = RegistryProtocol.serialize(document, ENV, UID);
        System.out.write((START + json + END).getBytes(StandardCharsets.UTF_8));
    }

    private static RootShell.Result executeFixture(String fixture) {
        String javaName = File.separatorChar == '\\' ? "java.exe" : "java";
        String java = new File(new File(System.getProperty("java.home"), "bin"), javaName).getPath();
        ProcessBuilder child = new ProcessBuilder(
                java, "-cp", System.getProperty("java.class.path"), RootShellTests.class.getName(), fixture);
        return RootShell.execute(child, "", 10000L);
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 0) {
            if ("snapshot".equals(args[0])) {
                emitSnapshot();
            } else {
                byte[] block = new byte[8192];
                for (int i = 0; i < 513; i++) System.out.write(block);
            }
            return;
        }
        RootShell.Result snapshot = executeFixture("snapshot");
        require(snapshot.isSuccess() && snapshot.stdout.startsWith(START) && snapshot.stdout.endsWith(END),
                "Large registry and trailing readiness section must both be received");
        String raw = snapshot.stdout.substring(START.length(), snapshot.stdout.length() - END.length());
        require(RegistryProtocol.parse(raw, ENV, UID).entries.size() == RegistryProtocol.MAX_ENTRIES,
                "Large registry must retain all entries");
        RootShell.Result oversized = executeFixture("oversized");
        require(!oversized.isSuccess() && !oversized.timedOut && oversized.stdout.isEmpty()
                        && !oversized.stderr.isEmpty(),
                "An oversized root response must report failure without exposing a partial status");
        System.out.println("ROOT_SHELL_TESTS_PASSED");
    }
}
