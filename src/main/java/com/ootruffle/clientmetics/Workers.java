package com.ootruffle.clientmetics;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/** The mod's background threads: daemons, so they never keep the game open, named for the log. */
public final class Workers {

    private Workers() {}

    /** One background thread running tasks in order. */
    public static ExecutorService single(String name) {
        return Executors.newSingleThreadExecutor(daemon(name, false));
    }

    /**
     * Makes daemon threads called {@code name} (with a number after it when {@code numbered}), which
     * log a task's uncaught exception instead of printing it to stderr.
     */
    public static ThreadFactory daemon(String name, boolean numbered) {
        final AtomicInteger count = new AtomicInteger();
        return task -> {
            final Thread thread = new Thread(task, numbered ? name + "-" + count.incrementAndGet() : name);
            thread.setDaemon(true);
            thread.setUncaughtExceptionHandler((t, e) -> Clientmetics.LOGGER.error("Uncaught exception on {}", t.getName(), e));
            return thread;
        };
    }
}
