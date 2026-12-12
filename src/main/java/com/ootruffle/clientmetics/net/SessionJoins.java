package com.ootruffle.clientmetics.net;

import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.compat.ClientTagCompat;
import java.io.IOException;
import java.util.concurrent.Callable;

/**
 * The Mojang session join Lunar's authenticator checks, made from the game's own logged-in
 * session (never a password or a typed-in token). Goes through ClientTag's queue when it's
 * installed; otherwise joins are kept a few seconds apart, which is all one mod needs.
 * <p>
 * Mojang rate-limits joins per account, so a join it refuses stops the rest for
 * {@link #RATE_LIMIT_PAUSE_MS} rather than queueing more of them.
 * <p>
 * An authenticator that opens its socket and then waits here for a join times out on the other end
 * (Lunar closes it with 1008 "Timed out while waiting for encryption response"), so those run their
 * whole exchange inside {@link #turn}: the wait comes first, then the socket and the join.
 */
public final class SessionJoins {

    private static final long MIN_GAP_MS = 2_500;
    private static final long RATE_LIMIT_PAUSE_MS = 60_000;

    private static final Object LOCK = new Object();
    private static long lastJoinAt;
    private static long pausedUntil;

    private SessionJoins() {}

    /**
     * Runs {@code body} (an authenticator exchange that makes one {@link #join}) once it's this
     * caller's turn, in ClientTag's queue when it has one. No lock of ours is held while ClientTag's
     * is waited for, so the two can't deadlock.
     */
    public static <T> T turn(Callable<T> body) throws Exception {
        if (ClientTagCompat.hasJoinTurn()) {
            return ClientTagCompat.joinTurn(body);
        }
        synchronized (LOCK) {
            waitTurn();
            try {
                return body.call();
            } finally {
                lastJoinAt = Math.max(lastJoinAt, System.currentTimeMillis());
            }
        }
    }

    private static void waitTurn() throws Exception {
        final long now = System.currentTimeMillis();
        if (now < pausedUntil) {
            // Fail fast: the caller backs off and retries, rather than queueing behind the pause.
            throw new IOException("Mojang session joins rate limited, pausing for " + (pausedUntil - now) / 1000 + "s");
        }
        final long wait = lastJoinAt + MIN_GAP_MS - now;
        if (wait > 0) {
            Thread.sleep(wait);
        }
    }

    public static void join(String serverId) throws Exception {
        if (ClientTagCompat.join(serverId)) {
            return;
        }
        synchronized (LOCK) {
            joinOwn(serverId);
        }
    }

    private static void joinOwn(String serverId) throws Exception {
        waitTurn();
        try {
            com.ootruffle.clientmetics.platform.Game.get().joinServer(serverId);
        } catch (Exception e) {
            if (String.valueOf(e.getMessage()).contains("RateLimiter")) {
                pausedUntil = System.currentTimeMillis() + RATE_LIMIT_PAUSE_MS;
                Clientmetics.LOGGER.warn("Mojang rate-limited a session join; pausing all logins for {}s",
                        RATE_LIMIT_PAUSE_MS / 1000);
            }
            throw e;
        } finally {
            lastJoinAt = System.currentTimeMillis();
        }
    }

}
