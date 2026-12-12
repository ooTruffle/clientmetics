package com.ootruffle.clientmetics.render;

import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.Consent;
import com.ootruffle.clientmetics.asset.Assets;
import com.ootruffle.clientmetics.asset.BadlionCatalog;
import com.ootruffle.clientmetics.asset.BadlionFiles;
import com.ootruffle.clientmetics.asset.Catalog;
import com.ootruffle.clientmetics.asset.DawnCatalog;
import com.ootruffle.clientmetics.asset.EssentialCatalog;
import com.ootruffle.clientmetics.asset.EssentialFiles;
import com.ootruffle.clientmetics.asset.LabyModCatalog;
import com.ootruffle.clientmetics.asset.LabyModFiles;
import com.ootruffle.clientmetics.cosmetic.BadlionAccount;
import com.ootruffle.clientmetics.cosmetic.BadlionCosmetic;
import com.ootruffle.clientmetics.cosmetic.DawnAccount;
import com.ootruffle.clientmetics.cosmetic.EquippedCosmetic;
import com.ootruffle.clientmetics.cosmetic.EssentialAccount;
import com.ootruffle.clientmetics.cosmetic.EssentialCosmeticManager;
import com.ootruffle.clientmetics.cosmetic.EssentialSnapshot;
import com.ootruffle.clientmetics.cosmetic.LabyModCosmeticManager;
import com.ootruffle.clientmetics.cosmetic.LunarAccount;
import com.ootruffle.clientmetics.cosmetic.LocalUnlock;
import com.ootruffle.clientmetics.cosmetic.Recolours;
import com.ootruffle.clientmetics.net.LabyModAccountApi;
import com.ootruffle.clientmetics.platform.Game;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.client.Minecraft;

/**
 * Whose cosmetics the wardrobe shows: your Lunar account ({@link LunarAccount}) or your Dawn
 * account ({@link DawnAccount}). Both screens draw the same grid from {@link Item}s and leave
 * loading, equipping and previews to the source. Render thread only.
 */
public abstract class WardrobeSource {

    /** One owned cosmetic, as a card. */
    public static final class Item {
        /** Unique across sources, for keys and thumbnails. */
        public final String key;
        /** Shared colour key. LabyMod inventory IDs are distinct from public catalogue IDs. */
        public final String colourKey;
        public final String name;
        /** Lunar category or Dawn type. */
        public final String category;
        public final boolean equipped;
        /** False when this mod can't draw it (Dawn's AVIF-only textures); it can still be equipped. */
        public final boolean drawable;
        /** The Lunar cosmetic ID, or -1 for Dawn. */
        public final int lunarId;
        /** The Dawn slug, or null for Lunar. */
        public final String dawnSlug;
        /** The Essential id, or null for Lunar and Dawn. */
        public final String essentialId;
        /** The Badlion cosmetic ID, or -1 for every other source. */
        public final int badlionId;

        /** One cosmetic uploaded to the Clientmetics server, coloured by its own key. */
        public static Item serverItem(String key, String colourKey, String name, String category, boolean equipped) {
            return new Item(key, colourKey, name, category, equipped, true, -1, null, null, -1);
        }

        /** One Badlion cosmetic (its ID is per type, so the key carries the type too). */
        public static Item badlion(String key, String name, String category, boolean equipped, boolean drawable, int id) {
            return new Item(key, key, name, category, equipped, drawable, -1, null, null, id);
        }

        Item(String key, String name, String category, boolean equipped, boolean drawable, int lunarId, String dawnSlug) {
            this(key, name, category, equipped, drawable, lunarId, dawnSlug, null);
        }

        Item(String key, String name, String category, boolean equipped, boolean drawable, int lunarId, String dawnSlug, String essentialId) {
            this(key, key, name, category, equipped, drawable, lunarId, dawnSlug, essentialId, -1);
        }

        private Item(String key, String colourKey, String name, String category, boolean equipped,
                     boolean drawable, int lunarId, String dawnSlug, String essentialId) {
            this(key, colourKey, name, category, equipped, drawable, lunarId, dawnSlug, essentialId, -1);
        }

        private Item(String key, String colourKey, String name, String category, boolean equipped,
                     boolean drawable, int lunarId, String dawnSlug, String essentialId, int badlionId) {
            this.key = key;
            this.colourKey = colourKey;
            this.name = name;
            this.category = category == null ? "" : category;
            this.equipped = equipped;
            this.drawable = drawable;
            this.lunarId = lunarId;
            this.dawnSlug = dawnSlug;
            this.essentialId = essentialId;
            this.badlionId = badlionId;
        }
    }

    public static final WardrobeSource LUNAR = new Lunar();
    public static final WardrobeSource DAWN = new Dawn();
    public static final WardrobeSource ESSENTIAL = new Essential();
    public static final WardrobeSource LABYMOD = new LabyMod();
    public static final WardrobeSource AURORA = new AuroraWardrobe();
    /** Your Gala Client account's cosmetics (capes drawn; the rest equippable without a preview). */
    public static final WardrobeSource GALA = new GalaWardrobe();
    public static final WardrobeSource LABYMOD_CATALOG = new LabyModCatalogPreview();
    /** Badlion's equipped outfit (read-only: Badlion doesn't expose what you own). */
    public static final WardrobeSource BADLION = new Badlion();
    /** The Clientmetics server's capes and other cosmetics (this mod's own among them). */
    public static final WardrobeSource CLIENTMETICS = new Clientmetics();

    /**
     * Shows this variant on its cape's wardrobe card, and wears it if you wear that card's cape
     * (choosing on another card leaves what you wear alone).
     */
    public static void pickCapeVariant(com.ootruffle.clientmetics.net.RecolourApi.Cape variant) {
        final Config c = Config.get();
        final String main = variant.variantOf() != null ? variant.variantOf() : variant.id();
        boolean wearingThisCape = false;
        for (java.util.List<com.ootruffle.clientmetics.net.RecolourApi.Cape> group : Clientmetics.capeGroups()) {
            if (group.get(0).id().equals(main)) {
                for (com.ootruffle.clientmetics.net.RecolourApi.Cape cape : group) {
                    wearingThisCape |= cape.id().equals(c.serverCape);
                }
            }
        }
        if (c.serverCapeVariants == null) {
            c.serverCapeVariants = new java.util.HashMap<>();
        }
        c.serverCapeVariants.put(main, variant.id());
        if (wearingThisCape) {
            Recolours.setOwnCape(variant.id()); // Saves the config too.
        } else {
            Config.save();
        }
    }

    /**
     * The Clientmetics tab's cape on this card and its variants (the cape first), or an empty list
     * if it isn't one of those capes or has none.
     */
    public static java.util.List<com.ootruffle.clientmetics.net.RecolourApi.Cape> capeVariants(Item item) {
        for (java.util.List<com.ootruffle.clientmetics.net.RecolourApi.Cape> group : Clientmetics.capeGroups()) {
            for (com.ootruffle.clientmetics.net.RecolourApi.Cape cape : group) {
                if (group.size() > 1 && com.ootruffle.clientmetics.asset.ServerCapes.path(cape).equals(item.key)) {
                    return group;
                }
            }
        }
        return java.util.Collections.emptyList();
    }

    private static WardrobeSource current = LabyModFiles.offlineCatalog() ? LABYMOD_CATALOG : LUNAR;

    /**
     * The source the wardrobe shows (kept while the game runs). If it was turned off, the first one
     * still on (Lunar if none are, so the screen has something to say why it's empty).
     */
    public static WardrobeSource current() {
        if (!current.available()) {
            final List<WardrobeSource> on = all();
            current = on.isEmpty() ? LUNAR : on.get(0);
        }
        return current;
    }

    public static void select(WardrobeSource source) {
        current = source;
        source.ensureLoaded();
    }

    /** The sources to offer as tabs. */
    public static List<WardrobeSource> all() {
        final List<WardrobeSource> out = new ArrayList<>();
        if (LUNAR.available()) {
            out.add(LUNAR);
        }
        if (DAWN.available()) {
            out.add(DAWN);
        }
        if (ESSENTIAL.available()) {
            out.add(ESSENTIAL);
        }
        if (LABYMOD.available()) {
            out.add(LABYMOD);
        } else if (LABYMOD_CATALOG.available()) {
            out.add(LABYMOD_CATALOG);
        }
        if (AURORA.available()) {
            out.add(AURORA);
        }
        if (GALA.available()) {
            out.add(GALA);
        }
        if (BADLION.available()) {
            out.add(BADLION);
        }
        if (CLIENTMETICS.available()) {
            out.add(CLIENTMETICS);
        }
        return out;
    }

    // Cache: the item lists are rebuilt only when the account state object changes.
    private Object cachedFor;
    private List<Item> cachedOwned = Collections.emptyList();
    private List<Item> cachedEquipped = Collections.emptyList();

    /** "Lunar" or "Dawn". */
    public abstract String name();

    public abstract boolean available();

    /** The account's state object, or null until it's loaded. */
    protected abstract Object state();

    public boolean loaded() {
        return state() != null;
    }

    public abstract String status();

    public abstract boolean busy();

    public abstract void refresh();

    public void onWardrobeClosed() {}

    public void selectPreview(Item item) {}

    public void ensureLoaded() {
        if (!loaded()) {
            refresh();
        }
    }

    public abstract int ownedCount();

    /** Owned cosmetics this install knows, in no particular order. */
    public List<Item> owned() {
        rebuild();
        return cachedOwned;
    }

    /** What's equipped, in the account's order. */
    public List<Item> equipped() {
        rebuild();
        return cachedEquipped;
    }

    public abstract void toggle(Item item);

    /** Whether this source can change its outfit from the wardrobe. */
    public boolean canToggle() { return true; }

    public boolean canToggle(Item item) { return canToggle(); }

    /** Whether equipped items have settings (Lunar's per-item flags and hat height, Essential's side and variant). */
    public abstract boolean hasSettings();

    /** Draws {@code entity} wearing this account's whole outfit. */
    public abstract void drawOutfit(EntityLivingBase entity, int x, int y, int w, int h, float yaw);

    /** Draws {@code entity} wearing only {@code item}, framed for its type. */
    public abstract void drawItem(EntityLivingBase entity, Item item, int x, int y, int w, int h);

    protected abstract void build(Object state, List<Item> owned, List<Item> equipped);

    private void rebuild() {
        final Object state = state();
        if (state == cachedFor) {
            return;
        }
        cachedFor = state;
        final List<Item> owned = new ArrayList<>();
        final List<Item> equipped = new ArrayList<>();
        if (state != null) {
            build(state, owned, equipped);
        }
        cachedOwned = Collections.unmodifiableList(owned);
        cachedEquipped = Collections.unmodifiableList(equipped);
    }

    /** A tab or card label for a category or type. */
    public static String pretty(String category) {
        if (category == null || category.isEmpty()) {
            return "Other";
        }
        // Essential's ids arrive upper-case (HAT, FULL_BODY), so normalise before matching and title-casing.
        category = category.toLowerCase(java.util.Locale.ROOT);
        switch (category) {
            case "dragon_wings":
            case "wing":
            case "wings":
                return "Wings";
            case "boot":
                return "Boots";
            case "cape":
                return "Cloak";
            default:
                final String s = category.replace('_', ' ');
                return Character.toUpperCase(s.charAt(0)) + s.substring(1);
        }
    }

    // ---- Lunar ----

    private static final class Lunar extends WardrobeSource {
        @Override public String name() { return "Lunar"; }
        @Override public boolean available() { return Config.get().lunarOn(); }
        @Override protected Object state() { return Catalog.get() == null ? null : LunarAccount.state(); }
        @Override public String status() { return LunarAccount.status(); }
        @Override public boolean busy() { return LunarAccount.isBusy(); }
        @Override public void refresh() { LunarAccount.refresh(); }
        @Override public boolean hasSettings() { return true; }

        @Override
        public int ownedCount() {
            final LunarAccount.State s = LunarAccount.state();
            return s == null ? 0 : s.owned.size();
        }

        @Override
        public void toggle(Item item) {
            if (item.lunarId >= 0) {
                LunarAccount.toggle(item.lunarId);
            }
        }

        @Override
        protected void build(Object raw, List<Item> owned, List<Item> equipped) {
            final LunarAccount.State state = (LunarAccount.State) raw;
            final Catalog catalog = Catalog.get();
            for (int id : state.owned) {
                final Catalog.Entry e = catalog.entry(id);
                if (e != null) {
                    owned.add(new Item("lunar:" + id, e.name, e.category, state.isEquipped(id), true, id, null));
                }
            }
            for (EquippedCosmetic c : state.equipped) {
                final Catalog.Entry e = catalog.entry(c.id);
                equipped.add(new Item("lunar:" + c.id, e == null ? "#" + c.id : e.name, e == null ? "" : e.category, true, e != null, c.id, null));
            }
        }

        @Override
        public void drawOutfit(EntityLivingBase entity, int x, int y, int w, int h, float yaw) {
            final LunarAccount.State state = LunarAccount.state();
            PreviewRenderer.draw(entity, state == null ? null : state.equipped, PreviewRenderer.FULL, x, y, w, h, yaw);
        }

        @Override
        public void drawItem(EntityLivingBase entity, Item item, int x, int y, int w, int h) {
            final Catalog catalog = Catalog.get();
            PreviewRenderer.draw(entity, Collections.singletonList(EquippedCosmetic.preview(item.lunarId)),
                    PreviewRenderer.framingFor(catalog == null ? null : catalog.entry(item.lunarId)), x, y, w, h, 0);
        }
    }

    // ---- Dawn ----

    private static final class Dawn extends WardrobeSource {
        @Override public String name() { return "Dawn"; }
        @Override public boolean available() { return Config.get().dawnOn() && DawnCatalog.get() != null; }
        @Override protected Object state() { return DawnCatalog.get() == null ? null : DawnAccount.state(); }
        @Override public String status() { return DawnAccount.status(); }
        @Override public boolean busy() { return DawnAccount.isBusy(); }
        @Override public void refresh() { DawnAccount.refresh(); }
        @Override public boolean hasSettings() { return false; }

        @Override
        public int ownedCount() {
            final DawnAccount.State s = DawnAccount.state();
            return s == null ? 0 : s.owned.size();
        }

        @Override
        public void toggle(Item item) {
            if (item.dawnSlug != null) {
                DawnAccount.toggle(item.dawnSlug);
            }
        }

        @Override
        protected void build(Object raw, List<Item> owned, List<Item> equipped) {
            final DawnAccount.State state = (DawnAccount.State) raw;
            final DawnCatalog catalog = DawnCatalog.get();
            for (String slug : state.owned) {
                final DawnCatalog.Entry e = catalog.entry(slug);
                if (e != null && DawnAccount.EQUIPPABLE.contains(e.type)) {
                    owned.add(item(e, state.isEquipped(slug)));
                }
            }
            for (Map.Entry<String, String> slot : state.slots.entrySet()) {
                final DawnCatalog.Entry e = catalog.entry(slot.getValue());
                equipped.add(e != null ? item(e, true) : new Item("dawn:" + slot.getValue(), slot.getValue(), "", true, false, -1, slot.getValue()));
            }
        }

        private static Item item(DawnCatalog.Entry e, boolean equipped) {
            final boolean drawable = e.hasReadableTexture() && ("cape".equals(e.type) || e.geo != null);
            return new Item("dawn:" + e.slug, e.name, e.type, equipped, drawable, -1, e.slug);
        }

        @Override
        public void drawOutfit(EntityLivingBase entity, int x, int y, int w, int h, float yaw) {
            final DawnAccount.State state = DawnAccount.state();
            if (state == null) {
                PreviewRenderer.draw(entity, null, PreviewRenderer.FULL, x, y, w, h, yaw);
            } else {
                PreviewRenderer.drawDawn(entity, state.slots.values(), PreviewRenderer.FULL, x, y, w, h, yaw);
            }
        }

        @Override
        public void drawItem(EntityLivingBase entity, Item item, int x, int y, int w, int h) {
            PreviewRenderer.drawDawn(entity, Collections.singletonList(item.dawnSlug), PreviewRenderer.framingForDawn(item.category),
                    x, y, w, h, 0);
        }
    }

    // ---- Essential ----

    private static final class Essential extends WardrobeSource {
        @Override public String name() { return "Essential"; }
        @Override public boolean available() {
            // Deliberately not gated on the catalogue: Essential only sends that over its socket, so
            // requiring it here would hide the tab for good whenever the connection isn't up — and
            // the tab is where the reason for that is shown.
            return Config.get().essentialOn();
        }
        @Override protected Object state() { return EssentialAccount.state(); }
        @Override public String status() { return EssentialAccount.status(); }
        @Override public boolean busy() { return EssentialAccount.isBusy(); }
        @Override public void refresh() { EssentialAccount.refresh(); }
        @Override public boolean hasSettings() { return true; }

        @Override
        public int ownedCount() {
            // What the wardrobe lists: Minecraft capes and "Cape Disabled" are owned but not shown.
            return owned().size();
        }

        @Override
        public void toggle(Item item) {
            if (item.essentialId != null) {
                EssentialAccount.toggle(item.essentialId);
            }
        }

        @Override
        protected void build(Object raw, List<Item> owned, List<Item> equipped) {
            final EssentialAccount.State state = (EssentialAccount.State) raw;
            final EssentialCatalog catalog = EssentialCatalog.get();
            if (state == null || catalog == null) {
                return;
            }
            for (String id : state.owned) {
                final EssentialCatalog.Entry entry = catalog.entry(id);
                if (EssentialCatalog.isWearable(entry)) {
                    owned.add(item(entry, state));
                }
            }
            for (Map.Entry<String, String> slot : state.slots.entrySet()) {
                final EssentialCatalog.Entry entry = catalog.entry(slot.getValue());
                // An equipped Minecraft cape stays listed so it can be taken off; BASE_* (an empty
                // slot's default), emotes and "Cape Disabled" aren't cosmetics to show.
                if (entry == null || !(EssentialCatalog.isWearable(entry) || entry.isMojangCape())) {
                    continue;
                }
                equipped.add(item(entry, state));
            }
        }

        private static Item item(EssentialCatalog.Entry entry, EssentialAccount.State state) {
            // Everything Essential ships, capes included, is drawn from its own geometry, except
            // Minecraft capes, which only the vanilla cape layer shows.
            final boolean drawable = !entry.isMojangCape() && !entry.geometries().isEmpty() && entry.textureFor("") != null;
            return new Item("essential:" + entry.id, entry.name, entry.type, state.isEquipped(entry.id),
                    drawable, -1, null, entry.id);
        }

        @Override
        public void drawOutfit(EntityLivingBase entity, int x, int y, int w, int h, float yaw) {
            PreviewRenderer.drawEssential(entity, selfSnapshot(), PreviewRenderer.FULL, x, y, w, h, yaw);
        }

        @Override
        public void drawItem(EntityLivingBase entity, Item item, int x, int y, int w, int h) {
            final EssentialAccount.State state = EssentialAccount.state();
            final EssentialSnapshot live = selfSnapshot();
            if (state == null || item.essentialId == null) {
                return;
            }
            final Map<String, String> one = new java.util.LinkedHashMap<>();
            final String slot = state.slotOf(item.essentialId) != null ? state.slotOf(item.essentialId) : item.category;
            one.put(slot, item.essentialId);
            final java.util.Map<String, com.google.gson.JsonArray> settings =
                    live != null && live.settings.containsKey(item.essentialId)
                            ? Collections.singletonMap(item.essentialId, live.settings.get(item.essentialId))
                            : Collections.<String, com.google.gson.JsonArray>emptyMap();
            final java.util.UUID player = live != null ? live.player : EssentialCosmeticManager.selfId();
            final EssentialSnapshot preview = new EssentialSnapshot(player, one, settings);
            PreviewRenderer.drawEssential(entity, preview, PreviewRenderer.framingForEssential(item.category),
                    x, y, w, h, 0);
        }

        /** The live outfit, which also carries per-cosmetic settings the account state leaves out. */
        private static EssentialSnapshot selfSnapshot() {
            return EssentialCosmeticManager.outfit(EssentialCosmeticManager.selfId());
        }
    }

    // ---- LabyMod ----

    private static final class LabyMod extends WardrobeSource {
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
                    com.ootruffle.clientmetics.Clientmetics.LOGGER.info(
                            "Loaded {} owned cosmetics from LabyConnect", result.inventory().size());
                    return result;
                } catch (Exception e) {
                    if (client != null) {
                        client.close();
                    }
                    com.ootruffle.clientmetics.Clientmetics.LOGGER.warn("Couldn't load LabyMod inventory: {}", e.toString());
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
                    com.ootruffle.clientmetics.Clientmetics.LOGGER.warn("Couldn't sync LabyMod wardrobe change: {}", e.toString());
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
            com.ootruffle.clientmetics.Clientmetics.LOGGER.info("Starting LabyConnect sign-in for the wardrobe");
            final LabyModAccountApi connection = LabyModAccountApi.connect(uuid, name);
            com.ootruffle.clientmetics.Clientmetics.LOGGER.info("LabyConnect signed in; requesting inventory over LabyConnect");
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
    }

    /** The public catalogue and the local outfit when the unlock flag is set. */
    private static final class LabyModCatalogPreview extends WardrobeSource {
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

    // ---- Badlion ----

    /**
     * What Badlion says you're wearing. Badlion's gateway reports an account's equipped cosmetics,
     * not the ones it owns, so the grid is the equipped outfit. The cape itself can be toggled on
     * and off locally (it is drawn by this mod); everything else stays read-only and is changed in
     * Badlion's Locker.
     */
    private static final class Badlion extends WardrobeSource {
        @Override public String name() { return "Badlion"; }
        @Override public boolean available() { return BadlionAccount.available(); }
        @Override protected Object state() { return BadlionAccount.state(); }
        @Override public String status() { return BadlionAccount.status(); }
        @Override public boolean busy() { return BadlionAccount.isBusy(); }
        @Override public void refresh() { BadlionAccount.refresh(); }
        @Override public void onWardrobeClosed() { BadlionAccount.clear(); }
        @Override public boolean canToggle(Item item) {
            return item.badlionId > 0 && "cape".equals(item.category);
        }
        @Override public boolean hasSettings() { return false; }

        @Override
        public int ownedCount() {
            final BadlionAccount.State s = BadlionAccount.state();
            return s == null ? 0 : s.equipped.size();
        }

        @Override
        public void toggle(Item item) {
            if (canToggle(item)) {
                BadlionAccount.toggle(item.badlionId);
            }
        }

        @Override
        protected void build(Object raw, List<Item> owned, List<Item> equipped) {
            final BadlionAccount.State state = (BadlionAccount.State) raw;
            final BadlionCatalog catalog = BadlionCatalog.get();
            for (BadlionCosmetic cosmetic : state.equipped) {
                final String type = cosmetic.type == null ? "" : cosmetic.type.toLowerCase(java.util.Locale.ROOT);
                final String known = catalog == null ? null : catalog.name(cosmetic.type, cosmetic.id);
                final String name = known != null ? known
                        : (type.isEmpty() ? "Cosmetic" : pretty(type)) + " #" + cosmetic.id;
                final boolean on = state.isEquipped(cosmetic);
                final Item item = Item.badlion("badlion:" + type + ":" + cosmetic.id, name, type, on, cosmetic.isCape(), cosmetic.id);
                owned.add(item);
                if (on) {
                    equipped.add(item);
                }
            }
        }

        @Override
        public void drawOutfit(EntityLivingBase entity, int x, int y, int w, int h, float yaw) {
            final BadlionAccount.State state = BadlionAccount.state();
            PreviewRenderer.drawBadlionCape(entity, state == null ? null : state.cape(),
                    PreviewRenderer.FULL, x, y, w, h, yaw);
        }

        @Override
        public void drawItem(EntityLivingBase entity, Item item, int x, int y, int w, int h) {
            if (!item.drawable || item.badlionId <= 0) {
                return;
            }
            PreviewRenderer.drawBadlionCape(entity, BadlionFiles.capePath(item.badlionId),
                    PreviewRenderer.BACK, x, y, w, h, 0);
        }
    }

    // ---- Clientmetics ----

    /**
     * The capes the Clientmetics server lets you pick (one at a time) and the other cosmetics
     * uploaded to it (one per slot; the bell collar and the ArkoSharks among them), from the last
     * sync. The tab is there when any of them is.
     */
    private static final class Clientmetics extends WardrobeSource {
        private String stateKey;
        private Object stateObject;

        @Override public String name() { return "Clientmetics"; }
        @Override public boolean available() { return !capes().isEmpty() || !items().isEmpty(); }
        // The same object while nothing changed, so the item lists are rebuilt only after a change.
        @Override protected Object state() {
            final Config c = Config.get();
            final StringBuilder key = new StringBuilder();
            key.append(c.serverCape).append(c.serverCapeVariants);
            for (com.ootruffle.clientmetics.net.RecolourApi.Cape cape : capes()) {
                key.append('|').append(cape);
            }
            key.append('|').append(c.serverItems);
            for (com.ootruffle.clientmetics.net.RecolourApi.Item item : items()) {
                key.append('|').append(item);
            }
            final String now = key.toString();
            if (!now.equals(stateKey)) {
                stateKey = now;
                stateObject = new Object();
            }
            return stateObject;
        }
        @Override public String status() {
            return (!capes().isEmpty() || !items().isEmpty()) && !Config.get().termsNoticeSeen
                    ? "Accept the Clientmetics notice to wear these." : "";
        }
        @Override public boolean busy() { return false; }
        @Override public void refresh() {}
        // A collar's settings (wear it, jingle, the strap's colour).
        @Override public boolean hasSettings() { return true; }
        @Override public int ownedCount() {
            return capes().size() + items().size();
        }

        private static java.util.List<com.ootruffle.clientmetics.net.RecolourApi.Item> items() {
            final Config c = Config.get();
            return c.enabled && c.recolours ? Recolours.availableItems() : Collections.emptyList();
        }

        /** The capes you may pick, each with its variants after it (a variant whose cape isn't there stands alone). */
        private static java.util.List<java.util.List<com.ootruffle.clientmetics.net.RecolourApi.Cape>> capeGroups() {
            final java.util.Map<String, java.util.List<com.ootruffle.clientmetics.net.RecolourApi.Cape>> groups = new java.util.LinkedHashMap<>();
            final java.util.Set<String> ids = new java.util.HashSet<>();
            for (com.ootruffle.clientmetics.net.RecolourApi.Cape cape : capes()) {
                ids.add(cape.id());
            }
            for (com.ootruffle.clientmetics.net.RecolourApi.Cape cape : capes()) {
                if (cape.variantOf() == null || !ids.contains(cape.variantOf())) {
                    groups.computeIfAbsent(cape.id(), k -> new java.util.ArrayList<>()).add(0, cape);
                }
            }
            for (com.ootruffle.clientmetics.net.RecolourApi.Cape cape : capes()) {
                if (cape.variantOf() != null && groups.containsKey(cape.variantOf())) {
                    groups.get(cape.variantOf()).add(cape);
                }
            }
            return new java.util.ArrayList<>(groups.values());
        }

        private static java.util.List<com.ootruffle.clientmetics.net.RecolourApi.Cape> capes() {
            final Config c = Config.get();
            return c.enabled && c.recolours ? Recolours.availableCapes() : Collections.emptyList();
        }

        @Override
        public void toggle(Item item) {
            final Config c = Config.get();
            final String itemId = com.ootruffle.clientmetics.asset.ServerItems.idOfKey(item.key);
            if (itemId != null) {
                Recolours.toggleOwnItem(itemId);
                return;
            }
            if (item.key.startsWith(com.ootruffle.clientmetics.asset.ServerCapes.PREFIX)) {
                for (com.ootruffle.clientmetics.net.RecolourApi.Cape cape : capes()) {
                    if (com.ootruffle.clientmetics.asset.ServerCapes.path(cape).equals(item.key)) {
                        Recolours.setOwnCape(cape.id().equals(c.serverCape) ? null : cape.id());
                    }
                }
            }
        }

        @Override
        protected void build(Object raw, List<Item> owned, List<Item> equipped) {
            final Config c = Config.get();
            // One card per cape and its variants: showing the one you wear, else the one last picked
            // on that card, else the cape itself.
            for (java.util.List<com.ootruffle.clientmetics.net.RecolourApi.Cape> group : capeGroups()) {
                com.ootruffle.clientmetics.net.RecolourApi.Cape shown = group.get(0);
                final String picked = c.serverCapeVariants == null ? null : c.serverCapeVariants.get(group.get(0).id());
                boolean worn = false;
                for (com.ootruffle.clientmetics.net.RecolourApi.Cape cape : group) {
                    if (cape.id().equals(picked) && !worn) {
                        shown = cape;
                    }
                    if (cape.id().equals(c.serverCape)) {
                        shown = cape;
                        worn = true;
                    }
                }
                final Item item = Item.serverItem(com.ootruffle.clientmetics.asset.ServerCapes.path(shown), shown.colourKey(0),
                        group.get(0).name(), "cape", worn);
                owned.add(item);
                if (item.equipped) equipped.add(item);
            }
            final java.util.Set<String> worn = new java.util.HashSet<>();
            for (com.ootruffle.clientmetics.net.RecolourApi.Item item : Recolours.ownItems()) {
                worn.add(item.id());
            }
            for (com.ootruffle.clientmetics.net.RecolourApi.Item uploaded : items()) {
                // The category is the slot: the wardrobe's previews frame by it.
                final Item item = Item.serverItem(com.ootruffle.clientmetics.asset.ServerItems.key(uploaded), uploaded.colourKey(),
                        uploaded.name(), uploaded.slot(), worn.contains(uploaded.id()));
                owned.add(item);
                if (item.equipped) equipped.add(item);
            }
        }

        @Override
        public void drawOutfit(EntityLivingBase entity, int x, int y, int w, int h, float yaw) {
            final java.util.Set<String> on = new java.util.HashSet<>();
            String cape = null;
            boolean back = false;
            for (Item item : equipped()) {
                if ("cape".equals(item.category)) {
                    cape = item.key;
                } else {
                    on.add(item.key);
                    back |= "wings".equals(item.category) || "back".equals(item.category);
                }
            }
            // Turned round to show a cape (or wings) off.
            PreviewRenderer.drawOwnWithCape(entity, on, cape, PreviewRenderer.FULL, x, y, w, h,
                    cape != null || back ? yaw + 180 : yaw);
        }

        /** How to frame an uploaded cosmetic's card, by its slot. */
        private static PreviewRenderer.Framing framingFor(String slot) {
            switch (slot) {
                case "hat":
                case "face":
                    return PreviewRenderer.framingForDawn("hat");
                case "back":
                    return PreviewRenderer.BACK;
                case "wings":
                    return PreviewRenderer.framingForDawn("wing");
                case "feet":
                    return PreviewRenderer.framingForDawn("boot");
                case "neck":
                case "left_shoulder":
                case "right_shoulder":
                    return PreviewRenderer.SHOULDER;
                default:
                    return PreviewRenderer.FULL;
            }
        }

        @Override
        public void drawItem(EntityLivingBase entity, Item item, int x, int y, int w, int h) {
            if ("cape".equals(item.category)) {
                PreviewRenderer.drawAuroraCape(entity, item.key, PreviewRenderer.framingForDawn("cape"), x, y, w, h, 0);
            } else if (item.key.startsWith(com.ootruffle.clientmetics.asset.ServerItems.KEY_PREFIX)) {
                PreviewRenderer.drawOwn(entity, Collections.singleton(item.key), framingFor(item.category), x, y, w, h, 0);
            } else {
                PreviewRenderer.drawOwn(entity, Collections.singleton(item.key), PreviewRenderer.SHOULDER, x, y, w, h, 0);
            }
        }
    }

}
