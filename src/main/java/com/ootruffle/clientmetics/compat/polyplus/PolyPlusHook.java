package com.ootruffle.clientmetics.compat.polyplus;

import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.Config;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Switches the PolyPlus hook off when something in it goes wrong, so a PolyPlus update can cost its
 * Clientmetics section but not keep crashing the game. Cosmetics still draw; PolyPlus then treats
 * our cloaks like any other mod's.
 * <p>
 * Off is remembered in {@code polyplus-hook-off.txt} for this pair of PolyPlus and Clientmetics
 * versions, so an update of either tries again (as does deleting the file). From the next launch
 * nothing is added to PolyPlus at all.
 * <p>
 * Has no PolyPlus types, so it can be used without PolyPlus.
 */
public final class PolyPlusHook {

    private static final String PACKAGE = "org.polyfrost.polyplus.";
    private static final String OURS = "com.ootruffle.clientmetics.compat.polyplus.";

    /** Our provider was added to PolyPlus, so an error there could be ours. */
    private static volatile boolean added;
    private static volatile boolean off = readOff();

    private PolyPlusHook() {}

    public static boolean isOff() {
        return off;
    }

    static void added() {
        added = true;
    }

    /** Something in the hook failed: turn it off. */
    public static void fail(String what, Throwable cause) {
        synchronized (PolyPlusHook.class) {
            if (off) {
                return;
            }
            off = true;
        }
        // Saved before logging, and neither may throw: this runs inside crashes and PolyPlus's drawing.
        String saved = "";
        try {
            Files.createDirectories(file().getParent());
            Files.write(file(), (versions() + "\n" + what + ": " + cause + "\n").getBytes(StandardCharsets.UTF_8));
            saved = " To try again sooner, delete " + file() + " and restart.";
        } catch (Throwable t) {
            // Off for this launch only.
        }
        try {
            Clientmetics.LOGGER.error(what + " failed; the PolyPlus hook is off until PolyPlus or Clientmetics updates."
                    + " Cosmetics still show." + saved, cause);
        } catch (Throwable t) {
            // Still off.
        }
    }

    /** The game crashed, or PolyCompose closed a screen, with this error: turn the hook off if it may be to blame. */
    public static void onError(Throwable error) {
        try {
            if (added && !off && involved(error, Collections.newSetFromMap(new IdentityHashMap<>()))) {
                fail("PolyPlus's cape code", error);
            }
        } catch (Throwable t) {
            // Never make a crash worse.
        }
    }

    /** Whether our hook or PolyPlus's cape code (which now handles our provider) is in the trace. */
    private static boolean involved(Throwable error, Set<Throwable> seen) {
        if (error == null || !seen.add(error)) {
            return false;
        }
        for (StackTraceElement frame : error.getStackTrace()) {
            final String type = frame.getClassName();
            if (type.startsWith(OURS) || type.startsWith(PACKAGE)
                    && (type.contains("Cape") || frame.getMethodName().contains("clientmetics$"))) {
                return true;
            }
        }
        for (Throwable suppressed : error.getSuppressed()) {
            if (involved(suppressed, seen)) {
                return true;
            }
        }
        return involved(error.getCause(), seen);
    }

    private static boolean readOff() {
        try {
            if (!Files.isRegularFile(file())) {
                return false;
            }
            final String saved = new String(Files.readAllBytes(file()), StandardCharsets.UTF_8);
            if (saved.startsWith(versions() + "\n")) {
                Clientmetics.LOGGER.warn("The PolyPlus hook is off because it failed before with these versions. Delete " + file() + " to try again.");
                return true;
            }
            Files.delete(file());
        } catch (Exception e) {
            Clientmetics.LOGGER.warn("Couldn't read " + file() + ": " + e);
        }
        return false;
    }

    private static Path file() {
        return Config.dir().resolve("polyplus-hook-off.txt");
    }

    private static String versions() {
        return "polyplus " + version("polyplus") + ", clientmetics " + version("clientmetics");
    }

    private static String version(String mod) {
        return FabricLoader.getInstance().getModContainer(mod)
                .map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("?");
    }
}
