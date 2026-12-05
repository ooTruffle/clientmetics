package com.ootruffle.clientmetics.asset;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ootruffle.clientmetics.Clientmetics;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Badlion's cosmetic catalogue, for the names the wardrobe shows. Badlion ships it as
 * {@code blc/cosmetics/cosmetics.json} inside the asset archive its launcher keeps at
 * {@code .minecraft/assets/blclient/objects/data*.jar}; nothing is downloaded or bundled, so
 * without a Badlion install the wardrobe falls back to cosmetic IDs.
 *
 * <p>Format: {@code {"registeredCosmetics":{"CAPE":[{"cosmeticId":1438,"name":"…"}],"HAT":[…]}}}.
 * Loaded once, off the client thread.
 */
public final class BadlionCatalog {

    private static volatile BadlionCatalog instance;
    private static volatile boolean attempted;

    /** Cosmetic type (as Badlion sends it, upper case) to cosmetic ID to name. */
    private final Map<String, Map<Integer, String>> names;

    private BadlionCatalog(Map<String, Map<Integer, String>> names) {
        this.names = names;
    }

    /** The loaded catalogue, or null if it isn't loaded (or there's no Badlion install). */
    public static BadlionCatalog get() {
        return instance;
    }

    /** Reads the catalogue from the Badlion install if it hasn't been read yet. Blocking. */
    public static synchronized void load() {
        if (attempted) {
            return;
        }
        attempted = true;
        try {
            final String json = readCatalogue();
            if (json == null) {
                Clientmetics.LOGGER.info("No Badlion install to read cosmetic names from");
                return;
            }
            final JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            final JsonObject registered = root.getAsJsonObject("registeredCosmetics");
            if (registered == null) {
                return;
            }
            final Map<String, Map<Integer, String>> names = new HashMap<>();
            for (Map.Entry<String, JsonElement> type : registered.entrySet()) {
                if (!type.getValue().isJsonArray()) {
                    continue;
                }
                final Map<Integer, String> byId = new HashMap<>();
                final JsonArray list = type.getValue().getAsJsonArray();
                for (JsonElement element : list) {
                    if (!element.isJsonObject()) {
                        continue;
                    }
                    final JsonObject entry = element.getAsJsonObject();
                    if (!entry.has("cosmeticId") || !entry.has("name")) {
                        continue;
                    }
                    final String name = entry.get("name").getAsString();
                    if (!name.isEmpty()) {
                        byId.put(entry.get("cosmeticId").getAsInt(), name);
                    }
                }
                names.put(type.getKey().toUpperCase(Locale.ROOT), Collections.unmodifiableMap(byId));
            }
            instance = new BadlionCatalog(Collections.unmodifiableMap(names));
            int total = 0;
            for (Map<Integer, String> byId : names.values()) {
                total += byId.size();
            }
            Clientmetics.LOGGER.info("Loaded Badlion cosmetic catalogue: {} cosmetics", total);
        } catch (Exception e) {
            Clientmetics.LOGGER.warn("Couldn't read Badlion's cosmetic catalogue: {}", e.toString());
        }
    }

    /** The name of one cosmetic, or null if this install doesn't know it. */
    public String name(String type, int id) {
        if (type == null) {
            return null;
        }
        final Map<Integer, String> byId = names.get(type.toUpperCase(Locale.ROOT));
        return byId == null ? null : byId.get(id);
    }

    private static String readCatalogue() throws IOException {
        for (Path objects : assetDirs()) {
            // Older Badlion layouts kept the file loose.
            final Path loose = objects.resolve("blc").resolve("cosmetics").resolve("cosmetics.json");
            if (Files.isRegularFile(loose)) {
                return new String(Files.readAllBytes(loose), StandardCharsets.UTF_8);
            }
            try (DirectoryStream<Path> jars = Files.newDirectoryStream(objects, "data*.jar")) {
                for (Path jar : jars) {
                    try (ZipFile zip = new ZipFile(jar.toFile())) {
                        final ZipEntry entry = zip.getEntry("blc/cosmetics/cosmetics.json");
                        if (entry == null) {
                            continue;
                        }
                        try (InputStream in = zip.getInputStream(entry)) {
                            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                        }
                    } catch (IOException ignored) {
                        // Another data jar may hold it.
                    }
                }
            } catch (IOException ignored) {
                // Try the next install.
            }
        }
        return null;
    }

    /** Badlion's asset objects: this game's folder and the default one, when they exist. */
    static java.util.List<Path> assetDirs() {
        final java.util.List<Path> dirs = new java.util.ArrayList<>(2);
        final Path own = FabricLoader.getInstance().getGameDir().resolve("assets").resolve("blclient").resolve("objects");
        if (Files.isDirectory(own)) {
            dirs.add(own);
        }
        final String appData = System.getenv("APPDATA");
        final String home = System.getProperty("user.home", ".");
        final Path minecraft;
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac")) {
            minecraft = java.nio.file.Paths.get(home, "Library", "Application Support", "minecraft");
        } else if (appData != null && !appData.isEmpty()) {
            minecraft = java.nio.file.Paths.get(appData, ".minecraft");
        } else {
            minecraft = java.nio.file.Paths.get(home, ".minecraft");
        }
        final Path fallback = minecraft.resolve("assets").resolve("blclient").resolve("objects");
        if (Files.isDirectory(fallback) && !fallback.equals(own)) {
            dirs.add(fallback);
        }
        return dirs;
    }
}
