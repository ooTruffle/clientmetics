package com.ootruffle.clientmetics.net;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * The plain downloads every source shares: a GET that has to answer 200, read with a size limit, and
 * saving a file so a crash never leaves half of it. Calls with their own needs (sign-in, POST bodies,
 * redirect checks per hop, progress) open their own connection but still read through {@link #readLimited}.
 */
public final class Http {

    private Http() {}

    /** Starts a GET of {@code url}, with the mod's User-Agent and 10 s / 20 s timeouts. */
    public static Get get(String url) {
        return new Get(url);
    }

    public static final class Get {
        private final String url;
        private int connectMillis = 10_000;
        private int readMillis = 20_000;
        private boolean followRedirects = true;
        private String accept;

        private Get(String url) {
            this.url = url;
        }

        public Get timeouts(int connectMillis, int readMillis) {
            this.connectMillis = connectMillis;
            this.readMillis = readMillis;
            return this;
        }

        /** Refuses redirects (a 3xx fails) rather than following them. */
        public Get noRedirects() {
            this.followRedirects = false;
            return this;
        }

        public Get accept(String accept) {
            this.accept = accept;
            return this;
        }

        /** The body of a 200 reply, failing past {@code maxBytes}. Blocking. */
        public byte[] fetch(long maxBytes) throws IOException {
            final HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(connectMillis);
            conn.setReadTimeout(readMillis);
            conn.setInstanceFollowRedirects(followRedirects);
            conn.setRequestProperty("User-Agent", LunarSocket.USER_AGENT);
            if (accept != null) {
                conn.setRequestProperty("Accept", accept);
            }
            try {
                final int status = conn.getResponseCode();
                if (status != 200) {
                    throw new IOException("HTTP " + status + " for " + withoutQuery(url));
                }
                try (InputStream in = conn.getInputStream()) {
                    return readLimited(in, maxBytes);
                }
            } finally {
                conn.disconnect();
            }
        }
    }

    /** All of {@code in}, failing as soon as it's more than {@code maxBytes}. */
    public static byte[] readLimited(InputStream in, long maxBytes) throws IOException {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
            if (out.size() > maxBytes) {
                throw new IOException("response larger than " + maxBytes + " bytes");
            }
        }
        return out.toByteArray();
    }

    /** Writes {@code data} beside {@code target} and moves it into place, making the folders first. */
    public static void writeAtomically(Path target, byte[] data) throws IOException {
        Files.createDirectories(target.getParent());
        final Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.write(tmp, data);
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
    }

    /** For messages: a URL without its query, which may hold a token. */
    private static String withoutQuery(String url) {
        try {
            final URI uri = URI.create(url);
            return uri.getScheme() + "://" + uri.getHost() + (uri.getPath() == null ? "" : uri.getPath());
        } catch (IllegalArgumentException e) {
            return "(bad URL)";
        }
    }
}
