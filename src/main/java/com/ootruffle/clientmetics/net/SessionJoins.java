package com.ootruffle.clientmetics.net;

import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.compat.ClientTagCompat;
import java.io.IOException;

/**
 * The Mojang session join Lunar's authenticator checks, made from the game's own logged-in
 * session (never a password or a typed-in token). Goes through ClientTag's queue when it's
 * installed; otherwise joins are kept a few seconds apart, which is all one mod needs.
 * <p>
 * Mojang rate-limits joins per account, so a join it refuses stops the rest for
 * {@link #RATE_LIMIT_PAUSE_MS} rather than queueing more of them.
 */
public final class SessionJoins {

    private static final long MIN_GAP_MS = 2_500;
    private static final long RATE_LIMIT_PAUSE_MS = 60_000;

    private static long lastJoinAt;
    private static long pausedUntil;

    private SessionJoins() {}

    public static synchronized void join(String serverId) throws Exception {
        if (ClientTagCompat.join(serverId)) {
            return;
        }
        final long now = System.currentTimeMillis();
        if (now < pausedUntil) {
            // Fail fast: the caller backs off and retries, rather than queueing behind the pause.
            throw new IOException("Mojang session joins rate limited, pausing for " + (pausedUntil - now) / 1000 + "s");
        }
        final long wait = lastJoinAt + MIN_GAP_MS - now;
        if (wait > 0) {
            Thread.sleep(wait);
        }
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
