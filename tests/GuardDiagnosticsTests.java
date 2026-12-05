package dev.themekeep.guard;

import io.github.libxposed.api.XposedInterface;
import dev.themekeep.shared.ProcessSession;
import java.util.Collections;
import java.util.List;
import org.json.JSONObject;

public final class GuardDiagnosticsTests {
    public static void run() throws Exception {
        ThemeKeepGuard guard = new ThemeKeepGuard();
        guard.initializeEvents();
        if (!ProcessSession.bootId().equals(onlyEvent(guard, "BOOT").optString("boot_id"))) {
            throw new AssertionError("BOOT must carry the observed boot ID or its fallback");
        }

        IllegalStateException failure = new IllegalStateException("worker stopped");
        try {
            guard.runValidationCycle(new WorkerChain(failure));
            throw new AssertionError("The worker exception must propagate");
        } catch (Throwable actual) {
            if (actual != failure) {
                throw new AssertionError("The original worker exception must propagate", actual);
            }
        }
        onlyEvent(guard, "WORKER_EXCEPTION");
        if (onlyEvent(guard, "CYCLE_FINISH").optJSONObject("data").getLong("errors") != 1) {
            throw new AssertionError("An aborted worker must count as a cycle error");
        }

        guard.logs.clear();
        WorkerChain success = new WorkerChain(null);
        try {
            if (guard.runValidationCycle(success) != success) {
                throw new AssertionError("The worker return value must propagate");
            }
        } catch (Throwable unexpected) {
            throw new AssertionError("Expected a successful second cycle", unexpected);
        }
        if (onlyEvent(guard, "CYCLE_FINISH").optJSONObject("data").getLong("errors") != 0) {
            throw new AssertionError("An aborted cycle must not affect a subsequent successful cycle");
        }
    }

    private static JSONObject onlyEvent(ThemeKeepGuard guard, String name) throws Exception {
        JSONObject found = null;
        for (String line : guard.logs) {
            if (line.startsWith("4:DIAG ")) {
                JSONObject event = new JSONObject(line.substring("4:DIAG ".length()));
                if (name.equals(event.optString("event"))) {
                    if (found != null) {
                        throw new AssertionError("Duplicate diagnostic event " + name);
                    }
                    found = event;
                }
            }
        }
        if (found == null) {
            throw new AssertionError("Missing diagnostic event " + name);
        }
        return found;
    }

    private static final class WorkerChain implements XposedInterface.Chain {
        private final RuntimeException failure;

        WorkerChain(RuntimeException failure) {
            this.failure = failure;
        }

        public Object getThisObject() { return this; }
        public List<Object> getArgs() { return Collections.emptyList(); }
        public Object getArg(int index) { throw new IndexOutOfBoundsException(); }
        public Object proceed(Object[] args) { return proceed(); }

        public Object proceed() {
            if (failure != null) {
                throw failure;
            }
            return this;
        }
    }
}
