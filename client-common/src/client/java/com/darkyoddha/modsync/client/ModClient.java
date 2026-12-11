package com.darkyoddha.modsync.client;

/**
 * The client's main logic. Starts ModSync when the game starts and answers the server:
 * <ul>
 * <li>Shows the privacy notice the first time a player joins a ModSync server and remembers the
 * answer per server (config/modsync/privacy_v2.dat). Nothing is sent to a server before the player
 * agrees.</li>
 * <li>Runs the handshake that proves to the server it is talking to a genuine ModSync client of the
 * same version, and sends the list of installed mods and active resource packs.</li>
 * <li>Opens the "missing / banned mods" screen when the server's rules are not met.</li>
 * <li>Starts the update check.</li>
 * </ul>
 *
 * <p><b>Not published.</b> It is part of ModSync's anti-cheat, so its code is not published: reading it would make it easier to write a bypass.
 */
public class ModClient {
    // Implementation not published.
}
