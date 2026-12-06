package com.ootruffle.clientmetics.asset;

import com.ootruffle.clientmetics.Clientmetics;
import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.net.RecolourApi;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;

/**
 * Capes uploaded to the Clientmetics server (with {@code server/upload-cape.mjs}) and handed out
 * to players by it. A cape is the vanilla 64x32 layout at any scale, or a strip of such frames from
 * top to bottom played at the cape's fps.
 * <p>
 * The texture path is {@code cmcape:<id>@<sha256>@<fps>}, so a re-uploaded cape is a new texture.
 * PNGs are kept in {@code config/clientmetics/server-capes/<sha256>.png} and checked against the
 * hash the server gave, both on download and when read back.
 */
public final class ServerCapes {

    public static final String PREFIX = "cmcape:";
    /** A download that failed (or a cape changed mid-download) is tried again after this long. */
    static final long RETRY_MS = 60_000;
    private static final int MAX_FRAMES = 64;

    private ServerCapes() {}

    /** The texture path for this cape. */
    public static String path(RecolourApi.Cape cape) {
        return PREFIX + cape.id() + "@" + cape.hash() + "@" + cape.fps();
    }

    static Textures.Decoded decode(String path) throws IOException {
        final String[] parts = path.substring(PREFIX.length()).split("@");
        if (parts.length != 3 || !parts[0].matches("[a-z0-9_-]{1,32}") || !parts[1].matches("[0-9a-f]{64}")) {
            throw new IOException("bad server cape path " + path);
        }
        final String id = parts[0];
        final String hash = parts[1];
        final int fps = Math.max(1, Math.min(60, Integer.parseInt(parts[2])));
        final BufferedImage image = Textures.readImage(path + ".png", png(id, hash));

        final int width = image.getWidth();
        final int frameHeight = width / 2;
        final int count = frameHeight > 0 && image.getHeight() % frameHeight == 0
                ? Math.min(MAX_FRAMES, image.getHeight() / frameHeight) : 0;
        if (count == 0) {
            // Not the expected layout (the server checks it, so only a stale cache): show it as is.
            return new Textures.Decoded(new BufferedImage[]{Textures.toCapeLayout(image)}, 1);
        }
        final BufferedImage[] frames = new BufferedImage[count];
        for (int i = 0; i < count; i++) {
            frames[i] = Textures.toCapeLayout(image.getSubimage(0, i * frameHeight, width, frameHeight));
        }
        final int[] timing = new int[count];
        Arrays.fill(timing, Math.max(1, 1000 / fps));
        return new Textures.Decoded(frames, timing);
    }

    private static byte[] png(String id, String hash) throws IOException {
        final Path file = Config.dir().resolve("server-capes").resolve(hash + ".png");
        if (Files.isRegularFile(file)) {
            final byte[] cached = Files.readAllBytes(file);
            if (hash.equals(VeloFiles.sha256(cached))) {
                return cached;
            }
            Files.deleteIfExists(file);
        }
        final byte[] data = RecolourApi.capePng(id);
        if (!hash.equals(VeloFiles.sha256(data))) {
            // Re-uploaded since the last sync: the next sync brings the new hash.
            throw new IOException("cape " + id + " changed on the server");
        }
        try {
            Files.createDirectories(file.getParent());
            final Path tmp = file.resolveSibling(hash + ".tmp");
            Files.write(tmp, data);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Clientmetics.LOGGER.warn("Couldn't cache server cape {}: {}", id, e.toString());
        }
        return data;
    }

}
