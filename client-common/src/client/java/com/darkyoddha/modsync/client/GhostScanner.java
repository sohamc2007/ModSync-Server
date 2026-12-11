package com.darkyoddha.modsync.client;

/**
 * Looks for "ghost clients": cheat code that is loaded into the game without being an
 * installed mod, so it never shows up in the mod list. Anything unexpected is reported to the server,
 * where the admin decides what happens (see threads.yml on the server). It only inspects the game's
 * own Java process, never other programs or files on the PC.
 *
 * <p><b>Not published.</b> It is part of ModSync's anti-cheat, so its code is not published: reading it would make it easier to write a bypass.
 */
public class GhostScanner {
    // Implementation not published.
}
