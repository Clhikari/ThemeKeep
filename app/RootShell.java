package dev.themekeep.app;

import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Runs bounded su shell scripts off the UI thread with separate stream draining. */
public final class RootShell {
    // One status response includes the registry, two allowlists and bounded journal/log excerpts.
    private static final int MAX_STDOUT_BYTES = 4 * 1024 * 1024;
    private static final int MAX_STDERR_BYTES = 256 * 1024;

    public static final class Result {
        public final int exitCode;
        public final String stderr;
        public final String stdout;
        public final boolean timedOut;
        public final boolean outputIncomplete;

        public Result(int exitCode, String stdout, String stderr, boolean timedOut) {
            this(exitCode, stdout, stderr, timedOut, false);
        }

        private Result(int exitCode, String stdout, String stderr, boolean timedOut, boolean outputIncomplete) {
            this.exitCode = exitCode;
            this.stdout = stdout;
            this.stderr = stderr;
            this.timedOut = timedOut;
            this.outputIncomplete = outputIncomplete;
        }

        public boolean isSuccess() {
            return !this.timedOut && this.exitCode == 0;
        }
    }

    private RootShell() {
    }

    /** Executes the given shell script inside an elevated su session with bounded wait time. */
    public static Result execute(String script, long timeoutMs) {
        return execute(new ProcessBuilder("su"), script, timeoutMs);
    }

    static Result execute(ProcessBuilder command, String script, long timeoutMs) {
        Process process = null;
        try {
            process = command.start();
            FutureTask<String> stdout = capture(process.getInputStream(), MAX_STDOUT_BYTES, true);
            FutureTask<String> stderr = capture(process.getErrorStream(), MAX_STDERR_BYTES, false);

            BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
            writer.write(script);
            if (!script.endsWith("\n")) {
                writer.write('\n');
            }
            writer.write("exit\n");
            writer.flush();
            writer.close();

            boolean finished = process.waitFor(Math.max(1000L, timeoutMs), TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                return new Result(-1, "", "Root 命令执行超时。", true);
            }
            try {
                return new Result(process.exitValue(), stdout.get(1, TimeUnit.SECONDS),
                        stderr.get(1, TimeUnit.SECONDS), false);
            } catch (TimeoutException e) {
                return new Result(-1, "", "Root 命令输出未读取完整。", false, true);
            } catch (ExecutionException e) {
                return new Result(-1, "", "Root 输出读取失败：" + e.getCause().getMessage(), false, true);
            }
        } catch (Throwable th) {
            if (process != null) {
                process.destroyForcibly();
            }
            String message = th.getMessage() != null ? th.getMessage() : th.getClass().getSimpleName();
            return new Result(-1, "", message, false);
        }
    }

    private static FutureTask<String> capture(InputStream stream, int limit, boolean requireComplete) {
        FutureTask<String> capture = new FutureTask<>(() -> {
            try (InputStream input = stream) {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                boolean truncated = false;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    int keep = Math.min(count, limit - output.size());
                    output.write(buffer, 0, keep);
                    truncated |= count > keep;
                }
                if (truncated && requireComplete) {
                    throw new IOException("输出超出 " + limit + " 字节上限。");
                }
                String text = output.toString(StandardCharsets.UTF_8.name());
                return truncated ? text + "\n[错误输出已截断]" : text;
            }
        });
        Thread thread = new Thread(capture);
        thread.setDaemon(true);
        thread.start();
        return capture;
    }
}
