package com.darkyoddha.modsync.client;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Remembers when this player sent "/modsync dump ..." or "/modsync screenshot ...".
 * DownloadHandler only accepts a file copy from the server if one of these
 * requests was made recently, so a server cannot push files to a player who
 * never asked for one.
 */
public final class AdminRequestTracker {

    private static final long WINDOW_MS = 5 * 60 * 1000L; // large dumps need an extra "confirm" click
    private static final int MAX_PENDING = 20;
    private static final Pattern REQUEST = Pattern.compile("^modsync\\s+(dump|screenshot)\\s+.+");

    private static final Deque<Long> pending = new ArrayDeque<>();

    private AdminRequestTracker() {
    }

    /** Called by ClientPacketListenerMixin for every command this client sends (without the leading '/'). */
    public static synchronized void onCommandSent(String command) {
        if (command == null) {
            return;
        }
        String normalized = command.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        if (REQUEST.matcher(normalized).matches()) {
            if (pending.size() >= MAX_PENDING) {
                pending.pollFirst();
            }
            pending.addLast(System.currentTimeMillis());
        }
    }

    /** Uses up one recent request. Returns false if the player did not ask for a file. */
    public static synchronized boolean consume() {
        long now = System.currentTimeMillis();
        while (!pending.isEmpty() && now - pending.peekFirst() > WINDOW_MS) {
            pending.pollFirst();
        }
        return pending.pollFirst() != null;
    }
}
