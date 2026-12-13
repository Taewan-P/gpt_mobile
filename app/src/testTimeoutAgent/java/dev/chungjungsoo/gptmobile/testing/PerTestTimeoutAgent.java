package dev.chungjungsoo.gptmobile.testing;

import java.lang.instrument.Instrumentation;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fails a JUnit test method that is still on the stack after the configured number of seconds.
 * A blocked {@code runBlocking} or a dispatcher wait otherwise holds the Gradle worker until the
 * job is killed, and the log never names the test.
 */
@SuppressWarnings({"deprecation", "removal"})
public final class PerTestTimeoutAgent {
    private PerTestTimeoutAgent() {
    }

    public static void premain(String args, Instrumentation instrumentation) {
        long timeoutMillis = 60_000L;
        if (args != null && !args.isBlank()) {
            timeoutMillis = Long.parseLong(args.trim()) * 1000L;
        }
        long limit = timeoutMillis;
        Thread watcher = new Thread(() -> watch(limit), "per-test-timeout");
        watcher.setDaemon(true);
        watcher.start();
    }

    private static void watch(long timeoutMillis) {
        Map<Long, Seen> running = new ConcurrentHashMap<>();
        while (!Thread.currentThread().isInterrupted()) {
            try {
                Thread.sleep(1_000L);
            } catch (InterruptedException stopped) {
                return;
            }
            long now = System.nanoTime();
            for (Map.Entry<Thread, StackTraceElement[]> entry : Thread.getAllStackTraces().entrySet()) {
                Thread thread = entry.getKey();
                if (thread == Thread.currentThread()) {
                    continue;
                }
                String test = testMethod(entry.getValue());
                if (test == null) {
                    running.remove(thread.getId());
                    continue;
                }
                Seen seen = running.get(thread.getId());
                if (seen == null || !seen.test.equals(test)) {
                    running.put(thread.getId(), new Seen(test, now));
                    continue;
                }
                long elapsedMillis = (now - seen.startedAtNanos) / 1_000_000L;
                if (!seen.stopped && elapsedMillis >= timeoutMillis) {
                    seen.stopped = true;
                    System.err.println(
                        "Per-test timeout after " + elapsedMillis + "ms in " + test
                            + ". The test is still inside JUnit's invokeExplosively."
                    );
                    stopTestThread(thread);
                }
            }
        }
    }

    @SuppressWarnings("removal")
    private static void stopTestThread(Thread thread) {
        try {
            thread.stop();
        } catch (UnsupportedOperationException | SecurityException error) {
            thread.interrupt();
            System.err.println("Could not stop the timed-out test thread: " + error);
        }
    }

    private static String testMethod(StackTraceElement[] stack) {
        int explosive = -1;
        for (int index = 0; index < stack.length; index++) {
            StackTraceElement frame = stack[index];
            if ("org.junit.runners.model.FrameworkMethod".equals(frame.getClassName())
                && "invokeExplosively".equals(frame.getMethodName())) {
                explosive = index;
                break;
            }
        }
        if (explosive <= 0) {
            return null;
        }
        for (int index = explosive - 1; index >= 0; index--) {
            String className = stack[index].getClassName();
            if (className.startsWith("org.junit.")
                || className.startsWith("java.lang.reflect.")
                || className.startsWith("java.lang.invoke.")
                || className.startsWith("jdk.internal.reflect.")
                || className.startsWith("sun.reflect.")) {
                continue;
            }
            return className + "#" + stack[index].getMethodName();
        }
        return null;
    }

    private static final class Seen {
        private final String test;
        private final long startedAtNanos;
        private boolean stopped;

        private Seen(String test, long startedAtNanos) {
            this.test = test;
            this.startedAtNanos = startedAtNanos;
        }
    }
}
