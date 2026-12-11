package com.darkyoddha.modsync.client.mixin;

import com.darkyoddha.modsync.client.AdminRequestTracker;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Records outgoing commands so DownloadHandler knows when the player requested a file copy. */
@Mixin(ClientPacketListener.class)
public class ClientPacketListenerMixin {

    // Typed in chat
    @Inject(method = "sendCommand", at = @At("HEAD"))
    private void modsync$onSendCommand(String command, CallbackInfo ci) {
        AdminRequestTracker.onCommandSent(command);
    }

    // Run from a clickable chat message (e.g. the modlist / confirm buttons)
    @Inject(method = "sendUnattendedCommand", at = @At("HEAD"))
    private void modsync$onSendUnattendedCommand(String command, Screen screen, CallbackInfo ci) {
        AdminRequestTracker.onCommandSent(command);
    }
}
