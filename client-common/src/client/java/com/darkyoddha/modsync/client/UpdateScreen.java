package com.darkyoddha.modsync.client;

import com.mojang.blaze3d.Blaze3D;
import java.net.URI;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.io.File;

public class UpdateScreen extends Screen {

    private final String latestVersion;
    private final UpdateChecker updateChecker;

    public UpdateScreen(String latestVersion, UpdateChecker updateChecker) {
        super(Component.literal("ModSync Update Available"));
        this.latestVersion = latestVersion;
        this.updateChecker = updateChecker;
    }

    @Override
    protected void init() {
        int centerX = this.width / 2;
        int bottomY = this.height - 40;

        // Button 1: No, remind later (Left)
        this.addRenderableWidget(Button.builder(Component.literal("Remind Later"), button -> {
            this.onClose();
        }).bounds(centerX - 160, bottomY, 100, 20).build());

        // Button 2: Don't ask again (Center)
        this.addRenderableWidget(Button.builder(Component.literal("Don't ask again"), button -> {
            updateChecker.setIgnoreUpdates(true);
            this.onClose();
        }).bounds(centerX - 50, bottomY, 100, 20).build());

        // Button 3: Yes, update now (Right)
        this.addRenderableWidget(Button.builder(Component.literal("Yes I agree"), button -> {
            // Redirect to Modrinth
            try {
                ModClient.openUri(new URI("https://modrinth.com/plugin/mod-sync"));
            } catch (Exception ignored) {
            }

            // Open mod directory
            File modsDir = new File(Platform.get().gameDir().toFile(), "mods");
            if (modsDir.exists()) {
                ModClient.openPath(modsDir.toPath());
            }

            // Close client
            Minecraft.getInstance().stop();
        }).bounds(centerX + 60, bottomY, 100, 20).build());
    }

    /** Minecraft 26.1 - 26.3 call this. */
    @Override
    public void extractRenderState(GuiGraphicsExtractor extractor, int mouseX, int mouseY, float delta) {
        super.extractRenderState(extractor, mouseX, mouseY, delta);
        drawContents(extractor);
    }

    /** Minecraft 26.4+ calls this (no override when built against 26.3, see ScreenCompat). */
    public void extractRenderState(GuiGraphicsExtractor extractor) {
        ScreenCompat.callSuper(SUPER_EXTRACT, this, extractor);
        drawContents(extractor);
    }

    private static final java.lang.invoke.MethodHandle SUPER_EXTRACT = ScreenCompat
            .superExtract(java.lang.invoke.MethodHandles.lookup(), UpdateScreen.class);

    private void drawContents(GuiGraphicsExtractor extractor) {

        int centerX = this.width / 2;
        int centerY = this.height / 2;

        // Draw ModSync Title
        extractor.centeredText(this.font, Component.literal("ModSync").withStyle(
                net.minecraft.ChatFormatting.BOLD, net.minecraft.ChatFormatting.GOLD), centerX, 20, 0xFFFFFFFF);

        // Draw Version Info
        extractor.centeredText(this.font, "New version available: " + latestVersion,
                centerX, 45, 0xFFFFFFFF);

        // Draw Description
        extractor.centeredText(this.font, "An update for ModSync Client is",
                centerX, 55, 0xFFAAAAAA);
        extractor.centeredText(this.font, "recommended for security and best",
                centerX, 65, 0xFFAAAAAA);
        extractor.centeredText(this.font, "compatibility with servers.",
                centerX, 75, 0xFFAAAAAA);
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return true;
    }
}
