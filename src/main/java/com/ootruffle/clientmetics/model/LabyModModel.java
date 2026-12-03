package com.ootruffle.clientmetics.model;

import com.google.gson.JsonObject;
import com.ootruffle.clientmetics.asset.Assets;
import com.ootruffle.clientmetics.asset.LabyModFiles;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** A LabyMod geometry and its optional Bedrock clips, shared by all texture variants. */
public record LabyModModel(int id, GeoModel geometry) {
    private static final Pattern TRIGGER = Pattern.compile("(?:^|\\s)-t\\s+([^\\s]+)");
    private static final Pattern WEIGHT = Pattern.compile("(?:^|\\s)-p\\s+(\\d{1,6})");

    private record Clips(GeoAnimation idle, GeoAnimation moving, GeoAnimation crouch,
                         GeoAnimation crouchMoving, GeoAnimation swim) {}

    public static LabyModModel get(int id) {
        return Assets.get("labymod-model", Integer.toString(id), key -> load(id), LabyModFiles.RETRY_MS);
    }

    private static LabyModModel load(int id) throws IOException {
        final JsonObject file = LabyModFiles.geometry(id);
        if (file == null) {
            return null;
        }
        final GeoModel geometry = GeoModel.parse(file);
        return geometry.isEmpty() ? null : new LabyModModel(id, geometry);
    }

    private static Clips loadAnimations(int id) throws IOException {
        final JsonObject clips = LabyModFiles.animation(id);
        if (clips == null || !clips.has("animations") || !clips.get("animations").isJsonObject()) {
            return null;
        }
        final Map<String, GeoAnimation> animations = GeoAnimation.parseFile(clips);
        final var raw = clips.getAsJsonObject("animations");
        return new Clips(select(animations, raw, "IDLE", "idle"), select(animations, raw, "MOVING", "move", "walk", "run", "flying"),
                select(animations, raw, "SNEAK_IDLE", "crouch", "sneak"), select(animations, raw, "SNEAK_MOVING"),
                select(animations, raw, "SWIMMING", "swim"));
    }

    public GeoAnimation animation(Molang.Scope scope) {
        final Clips animations = Assets.get("labymod-animation", Integer.toString(id),
                key -> loadAnimations(id), LabyModFiles.RETRY_MS);
        if (animations == null) {
            return null;
        }
        if (scope.get("query.is_swimming") != 0 && animations.swim() != null) {
            return animations.swim();
        }
        final boolean moving = scope.get("query.is_moving") != 0;
        if (scope.get("query.is_crouching") != 0) {
            final GeoAnimation crouch = moving ? animations.crouchMoving() : animations.crouch();
            if (crouch != null) {
                return crouch;
            }
        }
        if (moving && animations.moving() != null) {
            return animations.moving();
        }
        return animations.idle() != null ? animations.idle() : animations.moving();
    }

    private static GeoAnimation select(Map<String, GeoAnimation> animations, JsonObject raw, String trigger, String... names) {
        GeoAnimation best = null;
        int bestWeight = -1;
        for (String key : animations.keySet().stream().sorted().toList()) {
            final var field = raw.getAsJsonObject(key).get("anim_time_update");
            final String arguments = field != null && field.isJsonPrimitive() ? field.getAsString() : "";
            final var events = TRIGGER.matcher(arguments);
            if (events.find()) {
                if (List.of(events.group(1).split(",")).contains(trigger)) {
                    final var weights = WEIGHT.matcher(arguments);
                    final int weight = weights.find() ? Integer.parseInt(weights.group(1)) : 1;
                    if (weight > bestWeight) {
                        best = animations.get(key);
                        bestWeight = weight;
                    }
                }
                continue;
            }
            final String normalized = key.toLowerCase(Locale.ROOT);
            for (String name : names) {
                if (bestWeight < 0 && (normalized.equals(name) || normalized.endsWith("." + name) || normalized.endsWith("_" + name))) {
                    best = animations.get(key);
                    bestWeight = 0;
                }
            }
            if (best == null && "IDLE".equals(trigger) && animations.size() == 1) {
                best = animations.get(key);
            }
        }
        return best;
    }
}
