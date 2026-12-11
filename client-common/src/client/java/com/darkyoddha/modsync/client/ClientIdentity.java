package com.darkyoddha.modsync.client;

/**
 * The player's ModSync ID, used by servers that enable auto-auth.
 * <p>A random secret is created once and stored in ~/.modsync/identity. Each server gets a
 * DIFFERENT ID derived from that secret and the server's address, so an ID seen by one server
 * owner cannot be used to recognise the player on any other server. Deleting the file gives the
 * player a new identity.
 *
 * <p><b>Not published.</b> It is part of ModSync's anti-cheat, so its code is not published: reading it would make it easier to write a bypass.
 */
public class ClientIdentity {
    // Implementation not published.
}
