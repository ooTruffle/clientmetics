package com.ootruffle.clientmetics.render;

import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.Consent;
import com.ootruffle.clientmetics.asset.Assets;
import com.ootruffle.clientmetics.asset.LabyModCatalog;
import com.ootruffle.clientmetics.asset.LabyModFiles;
import com.ootruffle.clientmetics.cosmetic.LabyModCosmeticManager;
import com.ootruffle.clientmetics.cosmetic.LocalUnlock;
import com.ootruffle.clientmetics.cosmetic.Recolours;
import com.ootruffle.clientmetics.net.LabyModAccountApi;
import com.ootruffle.clientmetics.platform.Game;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.client.Minecraft;

/** The LabyMod wardrobe: your own LabyMod inventory, and (as {@link CatalogPreview}) the public catalogue. */
final class LabyModWardrobe extends WardrobeSource {
    private record Account(LabyModAccountApi client, Map<Integer, LabyModAccountApi.Cosmetic> inventory,
                           List<LabyModCatalog.Equipped> outfit, String message) {}

    private record View(Account account, LabyModCatalog catalog) {}

    private UUID requestedFor;
    private long outfitRevision;
    private CompletableFuture<Account> request;
    private Account previous;
    private View view;
    private final Map<String, PreviewRenderer.LabyModPreview> previews = new LinkedHashMap<>();
    private PreviewRenderer.LabyModPreview outfit = new PreviewRenderer.LabyModPreview(List.of(), null);

    @Override public String name() { return "LabyMod"; }
    @Override public boolean available() { return Config.get().enabled && Config.get().labymodOn() && !LabyModFiles.catalogPreview(); }
    @Override public boolean hasSettings() { return false; }

    @Override
    public boolean canToggle() {
        final Account account = account();
        return account != null && account.inventory() != null;
    }

    @Override
    public int ownedCount() {
        final Account account = account();
        return account == null || account.inventory() == null ? 0 : account.inventory().size();
    }

    private Account account() {
        return request != null && requestedFor.equals(Game.get().sessionId()) ? request.getNow(previous) : null;
    }

    @Override
    protected Object state() {
        final Account account = account();
        if (account == null || account.outfit() == null) {
            return null;
        }
        final LabyModCatalog catalog = account.outfit().isEmpty()
                && (account.inventory() == null || account.inventory().isEmpty()) ? null : LabyModCatalog.get();
        if (view == null || view.account() != account || view.catalog() != catalog) {
            view = new View(account, catalog);
        }
        return view;
    }

    @Override
    public String status() {
        if (busy()) {
            return "Connecting to Laby or syncing your outfit...";
        }
        final UUID uuid = Game.get().sessionId();
        if (uuid == null || uuid.version() != 4) {
            return "Sign in to Minecraft to connect to your LabyMod account.";
        }
        final Account account = account();
        return account == null ? "" : account.message();
    }

    @Override
    public boolean busy() {
        return request != null && requestedFor.equals(Game.get().sessionId()) && !request.isDone();
    }

    @Override
    public void ensureLoaded() {
        if (!canToggle()) {
            refresh();
        }
    }

    @Override
    public void refresh() {
        final UUID uuid = Game.get().sessionId();
        if (!available() || !Consent.accepted() || uuid == null || uuid.version() != 4 || busy()) {
            return;
        }
        final Account current = account();
        if (request != null && !uuid.equals(requestedFor)) {
            onWardrobeClosed();
        }
        final String name = Game.get().sessionName();
        start(uuid, current, () -> {
            LabyModAccountApi client = current == null ? null : current.client();
            try {
                client = connectIfNeeded(client, uuid, name);
                final Account result = fetch(client, "");
                Clientmetics.LOGGER.info(
                        "Loaded {} owned cosmetics from LabyConnect", result.inventory().size());
                return result;
            } catch (Exception e) {
                if (client != null) {
                    client.close();
                }
                Clientmetics.LOGGER.warn("Couldn't load LabyMod inventory: {}", e.toString());
                return readPublic(uuid, "Couldn't load your Laby inventory. Refresh to retry.");
            }
        });
    }

    @Override
    public void onWardrobeClosed() {
        final var pending = request;
        request = null;
        previous = null;
        view = null;
        previews.clear();
        outfit = new PreviewRenderer.LabyModPreview(List.of(), null);
        if (pending != null) {
            pending.thenAccept(account -> {
                if (account.client() != null) {
                    account.client().close();
                }
            });
        }
    }

    @Override
    public void toggle(Item item) {
        final Account current = account();
        if (!available() || !Consent.accepted() || busy() || current == null || current.inventory() == null
                || !item.key.startsWith("labymod:")) {
            return;
        }
        final int id = Integer.parseInt(item.key.substring("labymod:".length()));
        final var owned = current.inventory().get(id);
        if (owned == null) {
            return;
        }
        final UUID uuid = requestedFor;
        final String name = Game.get().sessionName();
        final boolean desired = !owned.enabled();
        start(uuid, current, () -> {
            LabyModAccountApi client = current.client();
            boolean saved = false;
            try {
                if (!uuid.equals(Game.get().sessionId())) {
                    throw new java.io.IOException("Minecraft account changed");
                }
                final LabyModAccountApi active = connectIfNeeded(client, uuid, name);
                if (active != client) {
                    client = active;
                    final var latest = client.cosmetics();
                    final var stillOwned = latest.get(id);
                    if (stillOwned == null || stillOwned.catalogId() != owned.catalogId()) {
                        return new Account(client, latest, List.of(), "This item is no longer in your inventory.");
                    }
                    if (stillOwned.enabled() == desired) {
                        return new Account(client, latest, List.of(), "Your Laby outfit is up to date.");
                    }
                }
                client.setEnabled(id, desired);
                saved = true;
                final var inventory = client.cosmetics();
                final var confirmed = inventory.get(id);
                final String message = confirmed != null && confirmed.enabled() == desired
                        ? "Saved to your Laby account." : "Laby accepted the change. Refresh to confirm your outfit.";
                return new Account(client, inventory, List.of(), message);
            } catch (Exception e) {
                client.close();
                Clientmetics.LOGGER.warn("Couldn't sync LabyMod wardrobe change: {}", e.toString());
                return readPublic(uuid, saved ? "Saved. Refresh to reload your inventory."
                        : "Couldn't confirm the change. Refresh before trying again.");
            }
        });
    }

    private static LabyModAccountApi connectIfNeeded(LabyModAccountApi client, UUID uuid, String name) throws Exception {
        if (client != null && client.reusable()) {
            return client;
        }
        if (client != null) {
            client.close();
        }
        Clientmetics.LOGGER.info("Starting LabyConnect sign-in for the wardrobe");
        final LabyModAccountApi connection = LabyModAccountApi.connect(uuid, name);
        Clientmetics.LOGGER.info("LabyConnect signed in; requesting inventory over LabyConnect");
        return connection;
    }

    private void start(UUID uuid, Account current, java.util.function.Supplier<Account> task) {
        requestedFor = uuid;
        previous = current;
        final long revision = ++outfitRevision;
        request = CompletableFuture.supplyAsync(task, Assets.EXECUTOR).thenApply(result -> {
            if (result.inventory() != null) {
                final var equipped = result.inventory().values().stream()
                        .filter(LabyModAccountApi.Cosmetic::enabled)
                        .map(item -> new LabyModCatalog.Equipped(item.catalogId(), item.data()))
                        .toList();
                LabyModCosmeticManager.rememberOwnOutfit(uuid, revision, equipped);
            }
            return result;
        });
    }

    private static Account fetch(LabyModAccountApi client, String message) throws java.io.IOException {
        return new Account(client, client.cosmetics(), List.of(), message);
    }

    private static Account readPublic(UUID uuid, String message) {
        return new Account(null, null, publicOutfit(uuid), message);
    }

    private static List<LabyModCatalog.Equipped> publicOutfit(UUID uuid) {
        try {
            return LabyModCatalog.equipped(LabyModFiles.freshUserdata(uuid));
        } catch (Exception e) {
            Clientmetics.debug("Couldn't load a public LabyMod outfit", e);
            return List.of();
        }
    }

    @Override
    protected void build(Object raw, List<Item> items, List<Item> equipped) {
        previews.clear();
        final View loaded = (View) raw;
        final var account = loaded.account();
        final var inventory = account.inventory() != null ? account.inventory().values()
                : account.outfit().stream().map(entry -> new LabyModAccountApi.Cosmetic(
                        entry.id(), entry.id(), null, true, entry.data())).toList();
        final List<LabyModCatalog.Item> models = new ArrayList<>();
        String cape = null;
        for (var owned : inventory) {
            final int id = owned.catalogId();
            final boolean enabled = owned.enabled();
            final String key = "labymod:" + owned.id();
            if (previews.containsKey(key)) {
                continue;
            }
            final LabyModCatalog catalog = loaded.catalog();
            final var description = catalog == null ? null : catalog.describe(id);
            final var model = catalog == null ? null
                    : catalog.resolve(new LabyModCatalog.Equipped(id, owned.data()));
            final boolean hasModel = model != null && LabyModRenderer.supports(model);
            final boolean isCape = id == 0;
            final String itemCape = isCape ? LabyModFiles.cape(requestedFor) : null;
            final String name = description != null ? description.name()
                    : owned.name() != null ? owned.name() : isCape ? "Cloak" : "Cosmetic #" + id;
            final String category = description != null ? description.category() : isCape ? "CLOAK" : "";
            final Item card = new Item(key, Recolours.labyModKey(id), name, category, enabled,
                    isCape || hasModel, -1, null, null);
            items.add(card);
            previews.put(key, new PreviewRenderer.LabyModPreview(hasModel ? List.of(model) : List.of(), itemCape));
            if (enabled) {
                equipped.add(card);
                if (hasModel) {
                    models.add(model);
                }
                if (isCape) {
                    cape = itemCape;
                }
            }
        }
        outfit = new PreviewRenderer.LabyModPreview(List.copyOf(models), cape);
    }

    @Override
    public void drawOutfit(EntityLivingBase entity, int x, int y, int w, int h, float yaw) {
        equipped();
        final var preview = state() == null ? new PreviewRenderer.LabyModPreview(List.of(), null) : outfit;
        PreviewRenderer.drawLabyMod(entity, preview, PreviewRenderer.FULL, x, y, w, h, yaw);
    }

    @Override
    public void drawItem(EntityLivingBase entity, Item item, int x, int y, int w, int h) {
        equipped();
        final var preview = previews.get(item.key);
        if (state() != null && preview != null) {
            final var model = preview.models().isEmpty() ? null : preview.models().get(0);
            PreviewRenderer.drawLabyMod(entity, preview, PreviewRenderer.framingForLabyMod(item.category, model),
                    x, y, w, h, 0);
        }
    }

    /** The public catalogue and the local outfit when the unlock flag is set. */
    static final class CatalogPreview extends WardrobeSource {
        private static final String ITEM_PREFIX = "labymod-catalog:";
        private record CatalogState(LabyModCatalog catalog, List<Integer> equipped) {}

        private final Map<String, PreviewRenderer.LabyModPreview> previews = new LinkedHashMap<>();
        private String selected;
        private CatalogState view;
        private PreviewRenderer.LabyModPreview outfit = new PreviewRenderer.LabyModPreview(List.of(), null);

        @Override public String name() { return "LabyMod"; }
        @Override public boolean available() { return LabyModFiles.catalogPreview(); }
        @Override protected Object state() {
            final var catalog = LabyModCatalog.get();
            if (catalog == null) {
                return null;
            }
            final List<Integer> equipped = LocalUnlock.laby();
            if (view == null || view.catalog() != catalog || view.equipped() != equipped) {
                view = new CatalogState(catalog, equipped);
            }
            return view;
        }
        @Override public String status() {
            if (!loaded()) {
                return LabyModFiles.offlineCatalog() ? "Offline catalog file unavailable." : "Loading LabyMod...";
            }
            return canToggle() ? "Click a card to equip or remove it locally."
                    : "Select a card with a preview to inspect it.";
        }
        @Override public boolean busy() { return false; }
        @Override public void refresh() {}
        @Override public boolean hasSettings() { return false; }
        @Override public boolean canToggle() { return LocalUnlock.ENABLED; }
        @Override public boolean canToggle(Item item) { return canToggle() && item.drawable; }
        @Override public int ownedCount() { return owned().size(); }
        @Override public void onWardrobeClosed() { selected = null; }

        @Override
        public void toggle(Item item) {
            if (canToggle(item) && item.key.startsWith(ITEM_PREFIX) && previews.containsKey(item.key)) {
                LocalUnlock.toggleLaby(Integer.parseInt(item.key.substring(ITEM_PREFIX.length())));
            }
        }

        @Override
        public void selectPreview(Item item) {
            if (item.drawable) {
                selected = item.key;
            }
        }

        @Override
        protected void build(Object state, List<Item> cards, List<Item> equipped) {
            final var snapshot = (CatalogState) state;
            final var catalog = snapshot.catalog();
            final var active = snapshot.equipped() == null ? java.util.Set.<Integer>of()
                    : new java.util.HashSet<>(snapshot.equipped());
            final boolean offline = LabyModFiles.offlineCatalog();
            final List<LabyModCatalog.Item> models = new ArrayList<>();
            String cape = null;
            previews.clear();
            for (var entry : catalog.descriptions().entrySet()) {
                final int id = entry.getKey();
                final String key = ITEM_PREFIX + id;
                final var description = entry.getValue();
                final var model = catalog.resolve(new LabyModCatalog.Equipped(id, new com.google.gson.JsonArray()));
                final boolean hasModel = model != null && LabyModRenderer.supports(model)
                        && (!offline || LabyModFiles.hasPreviewAssets(id, model.texture()));
                final boolean hasCape = id == 0 && (!offline || LabyModFiles.hasFixtureCape());
                final String capePath = hasCape ? LabyModFiles.cape(LabyModFiles.FIXTURE_CAPE) : null;
                if (hasModel || hasCape) {
                    previews.put(key, new PreviewRenderer.LabyModPreview(hasModel ? List.of(model) : List.of(), capePath));
                }
                final boolean isEquipped = active.contains(id);
                final Item card = new Item(key, Recolours.labyModKey(id), description.name(), description.category(),
                        isEquipped, hasModel || hasCape, -1, null, null);
                cards.add(card);
                if (isEquipped) {
                    equipped.add(card);
                    if (hasModel) {
                        models.add(model);
                    }
                    if (hasCape) {
                        cape = capePath;
                    }
                }
            }
            outfit = new PreviewRenderer.LabyModPreview(List.copyOf(models), cape);
        }

        @Override
        public void drawOutfit(EntityLivingBase entity, int x, int y, int w, int h, float yaw) {
            equipped();
            final var preview = canToggle() ? outfit : previews.get(selected);
            PreviewRenderer.drawLabyMod(entity, preview == null ? new PreviewRenderer.LabyModPreview(List.of(), null) : preview,
                    PreviewRenderer.FULL, x, y, w, h, yaw);
        }

        @Override
        public void drawItem(EntityLivingBase entity, Item item, int x, int y, int w, int h) {
            final var preview = previews.get(item.key);
            if (preview != null) {
                final var model = preview.models().isEmpty() ? null : preview.models().get(0);
                PreviewRenderer.drawLabyMod(entity, preview, PreviewRenderer.framingForLabyMod(item.category, model),
                        x, y, w, h, 0);
            }
        }
    }
}
