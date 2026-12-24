package com.ootruffle.clientmetics.render;

import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.Workers;
import com.ootruffle.clientmetics.asset.AuroraCapes;
import com.ootruffle.clientmetics.cosmetic.AuroraCosmeticManager;
import com.ootruffle.clientmetics.cosmetic.LocalUnlock;
import com.ootruffle.clientmetics.net.AuroraApi;
import com.ootruffle.clientmetics.platform.Game;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.minecraft.entity.EntityLivingBase;

/** Keeps the Aurora login and account data in memory while the wardrobe is open. */
final class AuroraWardrobe extends WardrobeSource {

    private static final Executor WORKER = Workers.single("Clientmetics-AuroraWardrobe");

    private record Result(AuroraApi.Account account, AuroraApi.Wardrobe wardrobe, String status, boolean saved) {}

    private UUID uuid;
    private AuroraApi.Account account;
    private AuroraApi.Wardrobe wardrobe;
    private CompletableFuture<Result> pending;
    private String status = "";

    @Override public String name() { return "Aurora"; }

    @Override public boolean available() {
        final Config config = Config.get();
        return config.enabled && config.auroraOn();
    }

    @Override protected AuroraApi.Wardrobe state() {
        finish();
        return wardrobe;
    }

    @Override public String status() { finish(); return status; }
    @Override public boolean busy() { finish(); return pending != null; }
    @Override public boolean hasSettings() { return false; }
    @Override public boolean canToggle() { return !LocalUnlock.ENABLED && state() != null && account != null; }

    @Override public boolean canToggle(Item item) {
        final String id = capeId(item);
        return id != null && canToggle() && wardrobe.capes().containsKey(id);
    }

    @Override public int ownedCount() {
        final AuroraApi.Wardrobe loaded = state();
        return loaded == null ? 0 : loaded.capes().size();
    }

    @Override public void refresh() {
        finish();
        if (pending != null || !available()) {
            return;
        }
        if (!Config.get().termsNoticeSeen) {
            status = "Accept the Clientmetics notice to connect to Aurora.";
            return;
        }
        final Game game = Game.get();
        final UUID requested = game.sessionId();
        final String username = game.sessionName();
        if (requested == null || username == null || username.isBlank()) {
            status = "Sign in to Minecraft to manage your Aurora capes.";
            return;
        }
        uuid = requested;
        final AuroraApi.Account existing = account;
        status = "Loading your Aurora capes...";
        pending = CompletableFuture.supplyAsync(() -> {
            try {
                final AuroraApi.Account session = existing == null ? AuroraApi.signIn(requested, username) : existing;
                return new Result(session, session.wardrobe(),
                        LocalUnlock.ENABLED ? "Aurora is read-only in local unlock mode." : "", false);
            } catch (Exception e) {
                Clientmetics.LOGGER.warn("Couldn't load Aurora wardrobe: {}", e.toString());
                return new Result(null, null, "Couldn't load your Aurora capes. Check your Minecraft login and try Refresh.", false);
            }
        }, WORKER);
    }

    @Override public void toggle(Item item) {
        if (busy() || !canToggle(item) || !available() || !Config.get().termsNoticeSeen) {
            return;
        }
        final AuroraApi.Account session = account;
        final String equipped = wardrobe.equipped();
        final String id = capeId(item);
        status = id.equals(equipped) ? "Removing Aurora cape..." : "Equipping Aurora cape...";
        pending = CompletableFuture.supplyAsync(() -> {
            try {
                return new Result(session, session.toggle(id, equipped), "Saved to Aurora.", true);
            } catch (IOException e) {
                return new Result(null, null, e.getMessage() + " Use Refresh to reload Aurora.", false);
            } catch (RuntimeException e) {
                Clientmetics.LOGGER.warn("Couldn't save Aurora cape: {}", e.toString());
                return new Result(null, null, "Couldn't save your Aurora cape. Use Refresh to reload Aurora.", false);
            }
        }, WORKER);
    }

    @Override public void onWardrobeClosed() {
        uuid = null;
        account = null;
        wardrobe = null;
        pending = null;
        status = "";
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
        account = result.account();
        if (result.wardrobe() != null) {
            wardrobe = result.wardrobe();
        }
        status = result.status();
        if (result.saved()) {
            AuroraCosmeticManager.refresh();
        }
    }

    @Override protected void build(Object raw, List<Item> owned, List<Item> equipped) {
        final AuroraApi.Wardrobe loaded = (AuroraApi.Wardrobe) raw;
        for (AuroraApi.Cape cape : loaded.capes().values()) {
            final boolean worn = cape.id().equals(loaded.equipped());
            final Item item = new Item(AuroraCapes.PREFIX + cape.id(), cape.label(), "cape",
                    worn, cape.drawable(), -1, null);
            owned.add(item);
            if (worn) {
                equipped.add(item);
            }
        }
    }

    @Override public void drawOutfit(EntityLivingBase entity, int x, int y, int w, int h, float yaw) {
        final AuroraApi.Wardrobe loaded = state();
        final String cape = loaded == null || loaded.equipped() == null
                ? null : AuroraCapes.PREFIX + loaded.equipped();
        PreviewRenderer.drawAuroraCape(entity, cape, PreviewRenderer.FULL, x, y, w, h, yaw + 180);
    }

    @Override public void drawItem(EntityLivingBase entity, Item item, int x, int y, int w, int h) {
        PreviewRenderer.drawAuroraCape(entity, item.key, PreviewRenderer.framingForDawn("cape"), x, y, w, h, 0);
    }

    private static String capeId(Item item) {
        return item.key.startsWith(AuroraCapes.PREFIX) ? item.key.substring(AuroraCapes.PREFIX.length()) : null;
    }
}
