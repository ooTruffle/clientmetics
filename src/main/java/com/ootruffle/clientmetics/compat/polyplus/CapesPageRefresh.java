package com.ootruffle.clientmetics.compat.polyplus;

/**
 * Keeps our cards on PolyPlus's Capes page current (see {@link ClientCapeCards}). PolyPlus builds
 * that page's entries once and reuses them until its cape order changes, so a client cape that
 * finishes downloading, or one you change, wouldn't show. For a while after the page was built, the
 * client tick compares your client capes with what the page shows once a second, and asks PolyPlus
 * to rebuild when they differ.
 * <p>
 * Has no PolyPlus types, so the tick can always call it; {@link ClientCapeCards} is only touched
 * once PolyPlus has built the page.
 */
public final class CapesPageRefresh {

    private static final long WATCH_MS = 5 * 60 * 1000;
    private static final long CHECK_MS = 1000;

    private static volatile long builtAt;
    private static long nextCheck;

    private CapesPageRefresh() {}

    /** PolyPlus just built the Capes page with our cards. */
    static void built() {
        builtAt = System.currentTimeMillis();
    }

    /** End of every client tick. Render thread. */
    public static void tick() {
        final long now = System.currentTimeMillis();
        if (builtAt == 0 || now - builtAt > WATCH_MS || now < nextCheck) {
            return;
        }
        nextCheck = now + CHECK_MS;
        ClientCapeCards.refreshIfChanged();
    }
}
