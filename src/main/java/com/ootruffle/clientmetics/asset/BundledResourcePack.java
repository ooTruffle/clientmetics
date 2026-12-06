package com.ootruffle.clientmetics.asset;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.data.IMetadataSection;
import net.minecraft.client.resources.data.IMetadataSerializer;
import net.minecraft.util.ResourceLocation;

/**
 * Puts the mod's own {@code assets/clientmetics} into the game's resources, and with them the
 * sounds of collars uploaded to the Clientmetics server, as {@code clientmetics:sounds/cmitem/<sha256>.ogg}
 * (see {@code ItemSounds}), so the game's sound engine can load them itself. Those are answered
 * from {@link ServerItems}' cache only, never downloaded here: a sound is only played once it's
 * downloaded. Textures don't need this: they're read through {@link AssetFiles}.
 */
public final class BundledResourcePack implements IResourcePack {

    public static final BundledResourcePack INSTANCE = new BundledResourcePack();
    private static final String DOMAIN = "clientmetics";
    private static final Pattern ITEM_SOUND = Pattern.compile("sounds/cmitem/([0-9a-f]{64})\\.ogg");

    private BundledResourcePack() {}

    /** Where the game finds an uploaded sound with this hash. */
    public static ResourceLocation itemSound(String hash) {
        return new ResourceLocation(DOMAIN, "sounds/cmitem/" + hash + ".ogg");
    }

    private static String path(ResourceLocation location) {
        return "/assets/" + location.getResourceDomain() + "/" + location.getResourcePath();
    }

    private static String itemSoundHash(ResourceLocation location) {
        if (!DOMAIN.equals(location.getResourceDomain())) {
            return null;
        }
        final Matcher m = ITEM_SOUND.matcher(location.getResourcePath());
        return m.matches() ? m.group(1) : null;
    }

    @Override
    public InputStream getInputStream(ResourceLocation location) throws IOException {
        final String hash = itemSoundHash(location);
        if (hash != null) {
            final byte[] data = ServerItems.cachedBytes(hash);
            if (data == null) {
                throw new FileNotFoundException(location.toString());
            }
            return new ByteArrayInputStream(data);
        }
        final InputStream in = DOMAIN.equals(location.getResourceDomain())
                ? BundledResourcePack.class.getResourceAsStream(path(location)) : null;
        if (in != null) {
            return in;
        }
        throw new FileNotFoundException(location.toString());
    }

    @Override
    public boolean resourceExists(ResourceLocation location) {
        final String hash = itemSoundHash(location);
        if (hash != null) {
            return ServerItems.cachedBytes(hash) != null;
        }
        return DOMAIN.equals(location.getResourceDomain()) && BundledResourcePack.class.getResource(path(location)) != null;
    }

    @Override
    public Set<String> getResourceDomains() {
        return Collections.singleton(DOMAIN);
    }

    @Override
    public <T extends IMetadataSection> T getPackMetadata(IMetadataSerializer serializer, String section) {
        return null;
    }

    @Override
    public BufferedImage getPackImage() throws IOException {
        throw new FileNotFoundException("pack.png");
    }

    @Override
    public String getPackName() {
        return "Clientmetics";
    }

}
