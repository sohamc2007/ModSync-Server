package com.darkyoddha.modsync.client.mixin;

import com.darkyoddha.modsync.client.ModClient;
import com.darkyoddha.modsync.client.UpdateChecker;
import com.darkyoddha.modsync.client.UpdateScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TitleScreen.class)
public class TitleScreenMixin {

    @Inject(at = @At("TAIL"), method = "init")
    private void onInit(CallbackInfo ci) {
        UpdateChecker checker = ModClient.getUpdateChecker();
        if (checker != null && checker.isUpdateAvailable() && !ModClient.hasShownUpdateScreen()) {
            ModClient.setShownUpdateScreen(true);
            Minecraft client = Minecraft.getInstance();
            client.execute(() -> client.setScreenAndShow(new UpdateScreen(checker.getLatestPluginVersion(), checker)));
        }
    }
}
