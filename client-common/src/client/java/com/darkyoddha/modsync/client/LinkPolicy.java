package com.darkyoddha.modsync.client;

import java.net.URI;
import java.util.Locale;

/**
 * The only download links ModSync will ever send to a client. Keep this in sync
 * with the server plugin's copy (com.ModSync.LinkPolicy).
 */
public final class LinkPolicy {

    private LinkPolicy() {
    }

    /**
     * Returns true only for https links to modrinth.com or to the Minecraft
     * section of curseforge.com. The URL is parsed, so look-alikes such as
     * "modrinth.com.evil.net" or "modrinth.com@evil.net" are rejected.
     */
    public static boolean isAllowed(String url) {
        if (url == null || url.isEmpty() || url.length() > 512) {
            return false;
        }
        try {
            URI uri = new URI(url);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null) {
                return false;
            }
            if (uri.getPort() != -1 && uri.getPort() != 443) {
                return false;
            }
            String host = uri.getHost();
            if (host == null) {
                return false;
            }
            host = host.toLowerCase(Locale.ROOT);
            String path = uri.getPath() == null ? "" : uri.getPath();

            if (host.equals("modrinth.com") || host.equals("www.modrinth.com")) {
                return true;
            }
            if (host.equals("www.curseforge.com") || host.equals("curseforge.com")) {
                return path.startsWith("/minecraft/");
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }
}
