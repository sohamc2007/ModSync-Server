package com.darkyoddha.modsync.client;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * Everything ModSync needs from the mod loader. The shared client code (client-common) only
 * talks to this class; client-fabric and client-neoforge each provide one implementation and
 * install it with {@link #set} before calling {@link ModClient#onInitializeClient}.
 */
public abstract class Platform {

    /**
     * One loaded mod.
     *
     * @param id        mod id
     * @param version   version string as the loader shows it
     * @param paths     files/folders the mod was loaded from (empty if unknown, e.g. a jar inside another jar)
     * @param directJar true if the mod was loaded straight from a file on disk (not nested in another jar,
     *                  not built in)
     */
    public record ModInfo(String id, String version, List<Path> paths, boolean directJar) {
        /** The first path, or null. */
        public Path path() {
            return paths.isEmpty() ? null : paths.get(0);
        }
    }

    private static Platform instance;

    public static void set(Platform platform) {
        instance = platform;
    }

    public static Platform get() {
        return instance;
    }

    /** "fabric" or "neoforge" (also the Modrinth loader name). */
    public abstract String loader();

    /** Display name of the loader, e.g. "Fabric". */
    public abstract String loaderName();

    public abstract List<ModInfo> mods();

    public Optional<ModInfo> mod(String id) {
        for (ModInfo mod : mods()) {
            if (mod.id().equals(id)) {
                return Optional.of(mod);
            }
        }
        return Optional.empty();
    }

    public abstract Path gameDir();

    public abstract Path configDir();

    /** True if the server we are connected to accepts this payload type. */
    public abstract boolean canSend(CustomPacketPayload.Type<?> type);

    public abstract void send(CustomPacketPayload payload);

    /** Extra jars the loader itself loads (libraries). Used by the anti-cheat (not published). */
    public List<Path> extraKnownPaths() {
        return List.of();
    }

    /** Loader-internal mod ids that are not real mods (never hashed or listed as installed jars). */
    public boolean isLoaderInternal(String id) {
        return id.equals("minecraft") || id.equals("java") || id.equals("fabricloader") || id.equals("neoforge");
    }

    // ------------------------------------------------------------------ shortcuts

    public static String modVersion() {
        return get().mod("modsync").map(ModInfo::version).orElse("2.0");
    }

    public static String minecraftVersion() {
        return get().mod("minecraft").map(ModInfo::version).orElse("");
    }

    public static boolean canSendPayload(CustomPacketPayload.Type<?> type) {
        return get().canSend(type);
    }

    public static void sendPayload(CustomPacketPayload payload) {
        get().send(payload);
    }
}
