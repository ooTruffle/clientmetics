package com.ootruffle.clientmetics.cosmetic;

import com.google.gson.JsonObject;

/** One entry from a player's Badlion outfit: {@code i} id, {@code t} type, {@code o} cosmetic data. */
public final class BadlionCosmetic {

    public final int id;
    public final String type;
    public final JsonObject extra;
    public final JsonObject global;

    private BadlionCosmetic(int id, String type, JsonObject extra, JsonObject global) {
        this.id = id;
        this.type = type;
        this.extra = extra;
        this.global = global;
    }

    public static BadlionCosmetic decode(JsonObject object) {
        final int id = object.has("i") ? object.get("i").getAsInt() : -1;
        final String type = object.has("t") ? object.get("t").getAsString() : "";
        final JsonObject extra = object.has("o") && object.get("o").isJsonObject()
                ? object.getAsJsonObject("o") : new JsonObject();
        final JsonObject global = object.has("h") && object.get("h").isJsonObject()
                ? object.getAsJsonObject("h") : new JsonObject();
        return new BadlionCosmetic(id, type, extra, global);
    }

    public boolean isCape() {
        return "CAPE".equals(type);
    }

    /** Dev only: a stand-in entry for the wardrobe autotest, with no Badlion data behind it. */
    public static BadlionCosmetic demo(int id, String type) {
        final JsonObject global = new JsonObject();
        if ("CAPE".equals(type)) {
            global.addProperty("cloakRenderType", "DYNAMIC_CURVE");
            global.addProperty("shoulders", true);
        }
        return new BadlionCosmetic(id, type, new JsonObject(), global);
    }
}
