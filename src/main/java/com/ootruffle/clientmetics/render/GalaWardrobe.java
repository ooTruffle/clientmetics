package com.ootruffle.clientmetics.render;

import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.Workers;
import com.ootruffle.clientmetics.asset.GalaCapes;
import com.ootruffle.clientmetics.cosmetic.GalaCosmeticManager;
import com.ootruffle.clientmetics.cosmetic.LocalUnlock;
import com.ootruffle.clientmetics.net.GalaApi;
import com.ootruffle.clientmetics.platform.Game;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.minecraft.entity.EntityLivingBase;

/**
 * The Gala tab under Other Clients: the cosmetics your Gala account owns, and what's in each slot.
 * Clicking a card puts it in its slot (replacing what was there) or empties the slot, with
 * {@code PUT /cosmetics/player}, the call Gala's own wardrobe makes, so Gala users see it too.
 * Only capes have previews; the rest can still be equipped. The sign-in token is shared with
 * {@link GalaCosmeticManager}, so the websocket and the wardrobe need one session join between them.
 */
final class GalaWardrobe extends WardrobeSource {

    private static final Executor WORKER = Workers.single("Clientmetics-GalaWardrobe");

    private record Result(GalaApi.Wardrobe wardrobe, String status, boolean signedIn) {}

    private UUID uuid;
    private GalaApi.Wardrobe wardrobe;
    private boolean signedIn;
    private CompletableFuture<Result> pending;
    private String status = "";

    @Override public String name() { return "Gala"; }

    @Override public boolean available() {
        final Config config = Config.get();
        return config.enabled && config.galaOn();
    }

    @Override protected GalaApi.Wardrobe state() {
        finish();
        return wardrobe;
    }

    @Override public String status() { finish(); return status; }
    @Override public boolean busy() { finish(); return pending != null; }
    @Override public boolean hasSettings() { return false; }
    @Override public boolean canToggle() { return !LocalUnlock.ENABLED && state() != null && signedIn; }

    @Override public boolean canToggle(Item item) {
        final Integer id = id(item);
        return id != null && canToggle() && wardrobe.owned().containsKey(id) && slotFor(wardrobe.owned().get(id)) != null;
    }

    @Override public int ownedCount() {
        final GalaApi.Wardrobe loaded = state();
        return loaded == null ? 0 : loaded.owned().size();
    }

    @Override public void refresh() {
        finish();
        if (pending != null || !available()) {
            return;
        }
        if (!Config.get().termsNoticeSeen) {
            status = "Accept the Clientmetics notice to connect to Gala.";
            return;
        }
        final Game game = Game.get();
        final UUID requested = game.sessionId();
        final String username = game.sessionName();
        if (requested == null || username == null || username.isBlank()) {
            status = "Sign in to Minecraft to manage your Gala cosmetics.";
            return;
        }
        uuid = requested;
        status = "Loading your Gala cosmetics...";
        pending = CompletableFuture.supplyAsync(() -> {
            try {
                final GalaApi.Wardrobe loaded = GalaApi.wardrobe(token(username));
                GalaCapes.remember(loaded.owned().values());
                return new Result(loaded, LocalUnlock.ENABLED ? "Gala is read-only in local unlock mode." : "", true);
            } catch (Exception e) {
                Clientmetics.LOGGER.warn("Couldn't load Gala wardrobe: {}", e.toString());
                return new Result(null, "Couldn't load your Gala cosmetics. Check your Minecraft login and try Refresh.", false);
            }
        }, WORKER);
    }

    @Override public void toggle(Item item) {
        if (busy() || !canToggle(item) || !available() || !Config.get().termsNoticeSeen) {
            return;
        }
        final Integer id = id(item);
        final GalaApi.Cosmetic cosmetic = wardrobe.owned().get(id);
        final String slot = slotFor(cosmetic);
        final Integer next = id.equals(wardrobe.equipped().get(slot)) ? null : id;
        final String username = Game.get().sessionName();
        status = next == null ? "Removing Gala " + WardrobeSource.pretty(cosmetic.type()).toLowerCase(java.util.Locale.ROOT) + "..."
                : "Equipping " + cosmetic.name() + "...";
        pending = CompletableFuture.supplyAsync(() -> {
            try {
                final String token = token(username);
                GalaApi.equip(token, slot, next);
                final GalaApi.Wardrobe saved = GalaApi.wardrobe(token);
                if (!Objects.equals(next, saved.equipped().get(slot))) {
                    return new Result(saved, "Gala hasn't confirmed the change. Use Refresh to check your outfit.", true);
                }
                GalaCosmeticManager.showOwn(slot, next);
                return new Result(saved, "Saved to Gala.", true);
            } catch (IOException e) {
                return new Result(null, e.getMessage() + ". Use Refresh to reload Gala.", false);
            } catch (Exception e) {
                Clientmetics.LOGGER.warn("Couldn't save Gala outfit: {}", e.toString());
                return new Result(null, "Couldn't save your Gala outfit. Use Refresh to reload Gala.", false);
            }
        }, WORKER);
    }

    @Override public void onWardrobeClosed() {
        uuid = null;
        wardrobe = null;
        signedIn = false;
        pending = null;
        status = "";
    }

    /** The websocket's token if it's still good, else a new sign-in it can use too. Worker thread. */
    private static String token(String username) throws Exception {
        final String kept = GalaCosmeticManager.token();
        if (kept != null) {
            return kept;
        }
        final String token = GalaApi.signIn(username);
        GalaCosmeticManager.shareToken(token);
        return token;
    }

    private void finish() {
        if (uuid != null && (!uuid.equals(Game.get().sessionId()) || !available())) {
            onWardrobeClosed();
        }
        if (pending == null || !pending.isDone()) {
            return;
        }
        final Result result = pending.join();
        pending = null;
        signedIn = result.signedIn();
        if (result.wardrobe() != null) {
            wardrobe = result.wardrobe();
        }
        status = result.status();
    }

    /** Which slot a cosmetic of this type goes in, or null for types not equipped through slots (emotes). */
    static String slotFor(GalaApi.Cosmetic cosmetic) {
        if (cosmetic == null) {
            return null;
        }
        return switch (cosmetic.type()) {
            case "cape", "backpack", "glasses", "wings", "hat", "aura", "boots", "shoulder", "pet", "nameplate" -> cosmetic.type();
            case "glove" -> "right_hand";
            default -> null;
        };
    }

    @Override protected void build(Object raw, List<Item> owned, List<Item> equipped) {
        final GalaApi.Wardrobe loaded = (GalaApi.Wardrobe) raw;
        for (GalaApi.Cosmetic cosmetic : loaded.owned().values()) {
            final String slot = slotFor(cosmetic);
            if (slot == null) {
                continue;
            }
            final boolean worn = cosmetic.id() == loaded.equipped().getOrDefault(slot, -1);
            final Item item = new Item(GalaCapes.path(cosmetic.id()), cosmetic.name(), cosmetic.type(),
                    worn, "cape".equals(cosmetic.type()), -1, null);
            owned.add(item);
            if (worn) {
                equipped.add(item);
            }
        }
    }

    @Override public void drawOutfit(EntityLivingBase entity, int x, int y, int w, int h, float yaw) {
        final GalaApi.Wardrobe loaded = state();
        final Integer cape = loaded == null ? null : loaded.equipped().get(GalaCosmeticManager.CAPE_SLOT);
        PreviewRenderer.drawAuroraCape(entity, cape == null ? null : GalaCapes.path(cape),
                PreviewRenderer.FULL, x, y, w, h, yaw + 180);
    }

    @Override public void drawItem(EntityLivingBase entity, Item item, int x, int y, int w, int h) {
        PreviewRenderer.drawAuroraCape(entity, "cape".equals(item.category) ? item.key : null,
                PreviewRenderer.framingForDawn("cape"), x, y, w, h, 0);
    }

    private static Integer id(Item item) {
        if (!item.key.startsWith(GalaCapes.PREFIX)) {
            return null;
        }
        try {
            return Integer.parseInt(item.key.substring(GalaCapes.PREFIX.length()));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
