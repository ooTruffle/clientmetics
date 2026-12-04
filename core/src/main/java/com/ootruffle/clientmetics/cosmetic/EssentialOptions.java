package com.ootruffle.clientmetics.cosmetic;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ootruffle.clientmetics.asset.AssetFiles;
import com.ootruffle.clientmetics.asset.Assets;
import com.ootruffle.clientmetics.asset.EssentialCatalog;
import com.ootruffle.clientmetics.asset.EssentialFiles;
import com.ootruffle.clientmetics.model.GeoCosmetic;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The choices an Essential cosmetic offers in its wardrobe settings: which side it's worn on (a
 * bracelet on either wrist) and which colour variant. Read from its files on a worker thread.
 */
public final class EssentialOptions {

    /** Sides it can be worn on, lower case, in Essential's order; empty if it has no sides. */
    public final List<String> sides;
    /** The side used when none is picked, or null. */
    public final String defaultSide;
    /** Its colour variants (the first is the default); empty or one if there's nothing to pick. */
    public final List<EssentialFiles.Variant> variants;

    /** How far it can be moved up and down, in pixels ({@code {min, max}}), or null if it can't be. */
    public final float[] heightRange;

    /** One press of the height buttons, in pixels. */
    public static final float HEIGHT_STEP = 0.5f;

    private EssentialOptions(List<String> sides, String defaultSide, List<EssentialFiles.Variant> variants, float[] heightRange) {
        this.sides = Collections.unmodifiableList(sides);
        this.defaultSide = defaultSide;
        this.variants = Collections.unmodifiableList(variants);
        this.heightRange = heightRange;
    }

    public boolean isEmpty() {
        return sides.size() < 2 && variants.size() < 2 && heightRange == null;
    }

    /** This cosmetic's options, or null while they're still being read. */
    public static EssentialOptions of(String cosmeticId) {
        return cosmeticId == null ? null : Assets.get("essential-options", cosmeticId, EssentialOptions::load);
    }

    private static EssentialOptions load(String id) throws Exception {
        final EssentialCatalog catalog = EssentialCatalog.get();
        final EssentialCatalog.Entry entry = catalog == null ? null : catalog.entry(id);
        if (entry == null) {
            throw new IllegalArgumentException("no Essential catalogue entry for " + id);
        }
        final Map<String, Set<String>> bones = new HashMap<>();
        for (String path : entry.geometries()) {
            final JsonObject geometry = new JsonParser().parse(new String(
                    AssetFiles.read(EssentialFiles.PREFIX + id + "/" + path), StandardCharsets.UTF_8)).getAsJsonObject();
            GeoCosmetic.readSides(geometry, bones);
        }
        final List<String> sides = new ArrayList<>();
        for (String side : GeoCosmetic.SIDE_ORDER) {
            if (bones.containsKey(side)) {
                sides.add(side);
            }
        }
        String defaultSide = GeoCosmetic.defaultSide(entry);
        if (defaultSide == null || !sides.contains(defaultSide)) {
            defaultSide = sides.isEmpty() ? null : sides.get(0);
        }
        return new EssentialOptions(sides, defaultSide, EssentialFiles.variants(entry), EssentialFiles.heightRange(entry));
    }
}
