package com.ootruffle.clientmetics.cosmetic;

import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.asset.BadlionCatalog;
import com.ootruffle.clientmetics.asset.Catalog;
import com.ootruffle.clientmetics.asset.DawnCatalog;
import com.ootruffle.clientmetics.asset.EssentialCatalog;
import com.ootruffle.clientmetics.asset.LabyModCatalog;
import com.ootruffle.clientmetics.net.RecolourApi;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.ChatComponentText;

/**
 * {@code /clientmetics cosmetics [player]} (or {@code /cm cosmetics [player]}): lists every cosmetic
 * a player is known to wear and which client it comes from, in chat and the log, so a cosmetic that
 * draws wrong can be told apart from the others and looked up by its id. Only reads what the
 * managers already have; it never fetches or loads anything. Client thread.
 */
public final class CosmeticList {

    private CosmeticList() {}

    /** One cosmetic: the client it's from, its slot or type, its name (or null) and id. */
    private record Line(String client, String slot, String name, String id) {}

    public static void run(String argument) {
        final Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null) {
            return;
        }
        final String query = argument == null ? "" : argument.trim();
        final String[] found = query.isEmpty()
                ? new String[]{mc.thePlayer.getName()} : find(mc, query);
        if (found == null) {
            chat(mc, "§c[Clientmetics] No player called " + query + " is in this world or the tab list.");
            return;
        }
        final String name = found[0];
        final UUID uuid = query.isEmpty() ? mc.thePlayer.getUniqueID() : UUID.fromString(found[1]);
        final List<Line> lines = collect(uuid);

        final StringBuilder log = new StringBuilder("Cosmetics on ").append(name).append(" (").append(uuid).append("):");
        if (lines.isEmpty()) {
            chat(mc, "§e[Clientmetics] §f" + name + "§7 has no known cosmetics (they may be out of range, or still loading).");
            log.append(" none known");
        } else {
            chat(mc, "§e[Clientmetics] §f" + name + "§7 wears " + lines.size() + " cosmetic" + (lines.size() == 1 ? "" : "s") + ":");
            for (Line line : lines) {
                final String shown = line.name() == null ? "§8(unknown name)" : "§f" + line.name();
                chat(mc, " §b" + line.client() + " §7" + line.slot() + ": " + shown + " §8#" + line.id());
                log.append("\n  ").append(line.client()).append(" ").append(line.slot()).append(": ")
                        .append(line.name() == null ? "(unknown name)" : line.name()).append(" #").append(line.id());
            }
        }
        Clientmetics.LOGGER.info(log.toString());
    }

    /** The name and UUID of the player called {@code query}: in the world first, then the tab list. */
    private static String[] find(Minecraft mc, String query) {
        if (mc.theWorld != null) {
            for (EntityPlayer player : mc.theWorld.playerEntities) {
                if (player.getName().equalsIgnoreCase(query)) {
                    return new String[]{player.getName(), player.getUniqueID().toString()};
                }
            }
        }
        if (mc.getNetHandler() != null) {
            for (NetworkPlayerInfo info : mc.getNetHandler().getPlayerInfoMap()) {
                if (info.getGameProfile() != null && query.equalsIgnoreCase(info.getGameProfile().getName())) {
                    return new String[]{info.getGameProfile().getName(), info.getGameProfile().getId().toString()};
                }
            }
        }
        try {
            final UUID uuid = UUID.fromString(query);
            return new String[]{query, uuid.toString()};
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static List<Line> collect(UUID uuid) {
        final List<Line> lines = new ArrayList<>();

        final RecolourApi.Cape serverCape = Recolours.serverCape(uuid);
        if (serverCape != null) {
            lines.add(new Line("Clientmetics", "cape", serverCape.name(), serverCape.id()));
        }
        for (RecolourApi.Item item : Recolours.serverItems(uuid)) {
            lines.add(new Line("Clientmetics", item.type(), item.name(), item.id()));
        }

        final Catalog lunar = Catalog.get();
        for (EquippedCosmetic cosmetic : CosmeticManager.outfit(uuid)) {
            final Catalog.Entry entry = lunar == null ? null : lunar.entry(cosmetic.id);
            lines.add(new Line("Lunar", entry == null ? "?" : entry.category, entry == null ? null : entry.name,
                    String.valueOf(cosmetic.id)));
        }

        final BadlionCatalog badlion = BadlionCatalog.get();
        for (BadlionCosmetic cosmetic : BadlionCosmeticManager.outfit(uuid)) {
            lines.add(new Line("Badlion", cosmetic.type.toLowerCase(java.util.Locale.ROOT),
                    badlion == null ? null : badlion.name(cosmetic.type, cosmetic.id), String.valueOf(cosmetic.id)));
        }

        final DawnCosmeticSnapshot dawn = DawnCosmeticManager.outfit(uuid);
        if (dawn != null) {
            final DawnCatalog catalog = DawnCatalog.get();
            for (Map.Entry<String, String> slot : dawn.equipped.entrySet()) {
                final DawnCatalog.Entry entry = catalog == null ? null : catalog.entry(slot.getValue());
                lines.add(new Line("Dawn", slot.getKey(), entry == null ? null : entry.name, slot.getValue()));
            }
        }

        final EssentialSnapshot essential = EssentialCosmeticManager.outfit(uuid);
        if (essential != null) {
            final EssentialCatalog catalog = EssentialCatalog.get();
            for (Map.Entry<String, String> slot : essential.equipped.entrySet()) {
                final EssentialCatalog.Entry entry = catalog == null ? null : catalog.entry(slot.getValue());
                final String variant = essential.variantOf(slot.getValue());
                final String name = entry == null ? null : entry.name + (variant.isEmpty() ? "" : " (" + variant + ")");
                lines.add(new Line("Essential", slot.getKey().toLowerCase(java.util.Locale.ROOT), name, slot.getValue()));
            }
        }

        final String velo = VeloCosmeticManager.cape(uuid);
        if (velo != null) {
            lines.add(new Line("Velo", "cape", null, velo));
        }

        final String labyCape = LabyModCosmeticManager.cape(uuid);
        if (labyCape != null) {
            lines.add(new Line("LabyMod", "cape", null, "0"));
        }
        final LabyModCatalog laby = LabyModCatalog.get();
        for (LabyModCatalog.Item item : LabyModCosmeticManager.models(uuid)) {
            final LabyModCatalog.Description description = laby == null ? null : laby.describe(item.id());
            lines.add(new Line("LabyMod", item.category() == null ? "?" : item.category(),
                    description == null ? null : description.name(), String.valueOf(item.id())));
        }

        final String aurora = AuroraCosmeticManager.cape(uuid);
        if (aurora != null) {
            lines.add(new Line("Aurora", "cape", null, aurora));
        }

        for (Map.Entry<String, Integer> slot : GalaCosmeticManager.outfit(uuid).entrySet()) {
            final com.ootruffle.clientmetics.net.GalaApi.Cosmetic cosmetic =
                    com.ootruffle.clientmetics.asset.GalaCapes.cached(slot.getValue());
            lines.add(new Line("Gala", slot.getKey(), cosmetic == null ? null : cosmetic.name(),
                    String.valueOf(slot.getValue())));
        }
        return lines;
    }

    private static void chat(Minecraft mc, String text) {
        mc.thePlayer.addChatMessage(new ChatComponentText(text));
    }

}
