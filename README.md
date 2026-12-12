# ModSync

ModSync is a Minecraft **client mod (Fabric and NeoForge)** plus a **Spigot/Paper server plugin**.
Server owners use it to make sure players join with the right mods and resource packs, and to catch
cheat clients and x-ray packs.

Download: [Modrinth](https://modrinth.com/plugin/mod-sync)

## Why only part of the source is here

ModSync is an anti-cheat. If all of its code were public, it would be easy to write a cheat that
gets past it. So this repository has two kinds of files:

- **Published in full:** everything that decides **what ModSync sends from your game and when**.
  That covers the privacy notice, mod and resource pack copies, downloads, the screens and the
  loader code. Also published: most of the server plugin (commands, storage, file transfers,
  update checks).
- **Not published:** the anti-cheat parts. Each of these files is still here, with a comment that
  explains what it does. Examples: `GhostScanner`, `XrayPackScanner`, `ModClient` (handshake) and
  `ConnectionEstablisher`.

This code **cannot be built**. The release jars are built from the full source, together with
build steps that are not published.

This repository shows the Minecraft 26.x code (26.1 – 26.4). The 1.21.x versions work the same way.

## What ModSync sends to a server

No information about your game is sent before you accept the **privacy notice** that ModSync shows
the first time you join each ModSync server. Until then the server only receives a "waiting for
consent" signal. If you choose "Leave Server", you are disconnected and nothing else is sent.

**When you join (after accepting):**

- the list of installed mods (mod IDs) and their file hashes
- the names of your active resource packs, and fingerprints (hashes) of their files if the server
  has banned packs
- your ModSync version, and a per-server ID used for auto-auth (see `ClientIdentity.java`)
- anti-cheat findings: unexpected code loaded into the game, x-ray resource packs

**Only when a server admin asks** (`/modsync screenshot`, `/modsync dump`):

- a screenshot of the **Minecraft window only** (scaled down to at most 1920 pixels wide)
- a copy of one installed mod jar (from your mods folder) or one resource pack (from
  `resourcepacks/`), picked by its exact name

ModSync never sends other files from your PC, and never looks at other programs. Downloads that a
server suggests (missing mods) only open Modrinth or CurseForge pages
(see [LinkPolicy.java](client-common/src/client/java/com/darkyoddha/modsync/client/LinkPolicy.java)).
A required mod is only installed automatically if its SHA-512 matches what the server expects.

Most of this code is in:

- [PrivacyScreen.java](client-common/src/client/java/com/darkyoddha/modsync/client/PrivacyScreen.java)
- [DumpHandler.java](client-common/src/client/java/com/darkyoddha/modsync/client/DumpHandler.java)
- [DownloadHandler.java](client-common/src/client/java/com/darkyoddha/modsync/client/DownloadHandler.java)
- [AdjustModsScreen.java](client-common/src/client/java/com/darkyoddha/modsync/client/AdjustModsScreen.java)
- [RequiredModInstaller.java](client-common/src/client/java/com/darkyoddha/modsync/client/RequiredModInstaller.java)

## Layout

```
client-common/    client code shared by both loaders
client-fabric/    Fabric entry point
client-neoforge/  NeoForge entry point
server-paper/     server plugin (Spigot, Paper and Paper forks)
```

## Use of AI

ModSync was written and maintained entirely by me up to version 3.1.

Since version 4.0 I have used Claude to keep up with demand for compatibility updates for new Minecraft versions (it is listed
as a co-author on those commits).

How I use it: Claude does not decide what ModSync does. I tell it **what** I want, **why**, and
often **how**: which features to add, how they should behave, what the security rules are and what
gets released. I then review and test the result on servers and clients before anything is
published. Every design decision, release and version is mine.

## License

**All Rights Reserved** (see [LICENSE](LICENSE)). This source is published so people can check
what ModSync does. It is **not** open source: you may read it, but you may not copy, modify or
redistribute it, or use it in other projects.
