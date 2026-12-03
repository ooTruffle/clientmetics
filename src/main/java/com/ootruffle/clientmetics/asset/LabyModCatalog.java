package com.ootruffle.clientmetics.asset;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Joins a player's equipped item settings to the shared LabyMod catalogue. */
public final class LabyModCatalog {
    private static final String KEY = "index";
    private final Map<Integer, Entry> entries;
    private final Map<Integer, Description> descriptions;

    private record Entry(String category, String attachment, PetPlacement pet, boolean replacesCape, boolean usesPlayerSkin,
                         String textureDirectory, String moveType,
                         float scale, int frameWidth, int frameHeight, int delay,
                         JsonArray options, JsonArray defaults) {
        Item resolve(Equipped equipped) {
            String texture = null;
            String textureId = null;
            UUID skin = null;
            float[] offset = null;
            boolean rightSide = false;
            final List<Integer> colours = new ArrayList<>();
            for (int i = 0; i < options.size(); i++) {
                final String option = stringAt(options, i, "");
                final String fallback = stringAt(defaults, i, "");
                final String value = stringAt(equipped.data(), i, fallback);
                switch (option) {
                    case "texture":
                        textureId = LabyModFiles.textureId(value);
                        if (textureId == null) {
                            textureId = LabyModFiles.textureId(fallback);
                        }
                        if (textureId != null) {
                            texture = LabyModFiles.texture(textureDirectory, textureId, frameWidth, frameHeight, delay);
                        }
                        break;
                    case "offset":
                        offset = offset(value);
                        break;
                    case "rgb":
                        colours.add(colour(value, fallback));
                        break;
                    case "mojang_uuid":
                        if (usesPlayerSkin) {
                            final String skinId = LabyModFiles.textureId(value);
                            final String defaultSkin = LabyModFiles.textureId(fallback);
                            if (skinId != null || defaultSkin != null) {
                                skin = UUID.fromString(skinId == null ? defaultSkin : skinId);
                            }
                        }
                        break;
                    case "side":
                    case "shoulder_side":
                        rightSide = "1".equals(value) || "right".equalsIgnoreCase(value);
                        break;
                    default:
                        break;
                }
            }
            if (texture == null && skin == null) {
                return null;
            }
            return new Item(equipped.id(), category, attachment, pet, replacesCape, moveType, scale, texture,
                    textureId == null ? "" : textureId.replace("-", ""), skin, rightSide, offset, List.copyOf(colours));
        }

        private static int colour(String value, String fallback) {
            if (value.matches("[0-9a-fA-F]{6}")) {
                return Integer.parseInt(value, 16);
            }
            return fallback.matches("[0-9a-fA-F]{6}") ? Integer.parseInt(fallback, 16) : 0xffffff;
        }

        private static float[] offset(String value) {
            final String[] parts = value.split(";");
            if (parts.length != 3) {
                return null;
            }
            try {
                final float[] result = new float[3];
                for (int i = 0; i < parts.length; i++) {
                    result[i] = Float.parseFloat(parts[i]);
                    if (!Float.isFinite(result[i]) || Math.abs(result[i]) > 64) {
                        return null;
                    }
                }
                return result;
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
    }

    public record Description(String name, String category) {}

    public record Equipped(int id, JsonArray data) {}

    public enum PetPlacement { NONE, SHOULDER, GROUND }

    public record Item(int id, String category, String attachment, PetPlacement pet, boolean replacesCape,
                       String moveType, float scale,
                       String texture, String textureId, UUID skin, boolean rightSide, float[] offset, List<Integer> colours) {}

    private LabyModCatalog(Map<Integer, Entry> entries, Map<Integer, Description> descriptions) {
        this.entries = entries;
        this.descriptions = descriptions;
    }

    public Map<Integer, Description> descriptions() {
        return Map.copyOf(descriptions);
    }

    public Description describe(int id) {
        return descriptions.get(id);
    }

    public static LabyModCatalog get() {
        return Assets.get("labymod-catalog", KEY, key -> parse(LabyModFiles.catalog()), LabyModFiles.RETRY_MS);
    }

    public Item resolve(Equipped equipped) {
        final Entry entry = entries.get(equipped.id());
        return entry == null ? null : entry.resolve(equipped);
    }

    public static List<Equipped> equipped(JsonObject data) {
        final List<Equipped> equipped = new ArrayList<>();
        for (JsonElement element : array(data, "c")) {
            if (element.isJsonObject()) {
                final JsonObject item = element.getAsJsonObject();
                final int id = integer(item, "i", -1);
                if (id >= 0) {
                    equipped.add(new Equipped(id, array(item, "d")));
                }
            }
        }
        return List.copyOf(equipped);
    }

    static LabyModCatalog parse(JsonObject root) {
        if (root == null) {
            return null;
        }
        final Map<Integer, Entry> entries = new HashMap<>();
        final Map<Integer, Description> descriptions = new HashMap<>();
        final JsonObject catalog = object(root, "cosmetics");
        if (catalog == null) {
            throw new IllegalArgumentException("missing LabyMod cosmetics catalogue");
        }
        for (var record : catalog.entrySet()) {
            if (!record.getValue().isJsonObject()) {
                continue;
            }
            final JsonObject data = record.getValue().getAsJsonObject();
            final int id = integer(data, "id", -1);
            final String rawCategory = string(data, "category").toUpperCase(Locale.ROOT);
            final String category = switch (rawCategory) {
                case "WINGS" -> "WING";
                case "AURAS" -> "AURA";
                default -> rawCategory;
            };
            final String name = string(data, "name");
            if (id >= 0 && !name.isBlank()) {
                descriptions.put(id, new Description(name, category));
            }
            final String attachment = string(data, "attached_to");
            final String type = string(data, "texture_type");
            final boolean pet = "PETS".equals(category);
            final boolean usesPlayerSkin = pet && "MOJANG_BOUND".equals(type);
            if (id <= 0 || !("HEAD".equals(attachment) || "BODY".equals(attachment) || pet && "ARM".equals(attachment))
                    || !("TYPE_BOUND".equals(type) || "USER_BOUND".equals(type) || usesPlayerSkin)) {
                continue;
            }
            final JsonObject ratio = object(data, "frame_aspect_ratio");
            float scale = 1;
            try {
                if (data.has("scale")) {
                    scale = data.get("scale").getAsFloat();
                }
            } catch (IllegalArgumentException | IllegalStateException | UnsupportedOperationException ignored) {
                continue;
            }
            if (!Float.isFinite(scale) || scale <= 0 || scale > 16) {
                continue;
            }
            final PetPlacement placement = !pet ? PetPlacement.NONE
                    : "WALKING_PET".equals(string(data, "type")) ? PetPlacement.GROUND : PetPlacement.SHOULDER;
            final boolean replacesCape = "CLOAK".equals(category) && "true".equals(string(data, "hide_cape"));
            entries.put(id, new Entry(category, attachment, placement, replacesCape, usesPlayerSkin, string(data, "texture_directory"),
                    string(data, "move_type"), scale, integer(ratio, "width", 0), integer(ratio, "height", 0),
                    Math.max(1, integer(data, "frame_animation_delay", 100)), array(data, "options"),
                    array(data, "default_data")));
        }
        return new LabyModCatalog(entries, descriptions);
    }

    private static JsonArray array(JsonObject object, String key) {
        final JsonElement value = object == null ? null : object.get(key);
        return value != null && value.isJsonArray() ? value.getAsJsonArray() : new JsonArray();
    }

    private static JsonObject object(JsonObject object, String key) {
        final JsonElement value = object.get(key);
        return value != null && value.isJsonObject() ? value.getAsJsonObject() : null;
    }

    private static int integer(JsonObject object, String key, int fallback) {
        final JsonElement value = object == null ? null : object.get(key);
        try {
            return value == null || !value.isJsonPrimitive() ? fallback : Integer.parseInt(value.getAsString());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static String string(JsonObject object, String key) {
        final JsonElement value = object.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }

    private static String stringAt(JsonArray array, int i, String fallback) {
        return i < array.size() && array.get(i).isJsonPrimitive() ? array.get(i).getAsString() : fallback;
    }
}
