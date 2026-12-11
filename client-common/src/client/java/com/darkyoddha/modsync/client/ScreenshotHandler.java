package com.darkyoddha.modsync.client;

/**
 * Takes the screenshot an admin asks for with /modsync screenshot.
 * <ul>
 * <li>Captures ONLY the Minecraft game window (what the game itself is showing), never the
 * desktop, other windows or anything outside the game.</li>
 * <li>Big screens are scaled down to 1920 pixels wide.</li>
 * <li>The image is written to a temporary file, sent to the server over the modsync:upload channel
 * (see DumpHandler.uploadFile) and the temporary file is deleted right after.</li>
 * <li>Only runs after the player accepted the privacy notice for that server.</li>
 * </ul>
 * How the capture works is not published: cheats try to hide themselves from screenshots.
 *
 * <p><b>Not published.</b> It is part of ModSync's anti-cheat, so its code is not published: reading it would make it easier to write a bypass.
 */
public class ScreenshotHandler {
    // Implementation not published.
}
