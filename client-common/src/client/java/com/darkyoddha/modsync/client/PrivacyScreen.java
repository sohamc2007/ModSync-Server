package com.darkyoddha.modsync.client;
/*
 * ModSync Privacy Consent Screen
 * This screen is displayed the first time a user joins a ModSync-enabled server.
 * It informs the user about the data shared (mods, packs, screenshots) and requires consent.
 */

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class PrivacyScreen extends Screen {

    private final String challenge;
    private final String serverAddress;
    private final java.util.function.Consumer<Boolean> onDecision;

    public PrivacyScreen(String challenge, String serverAddress, java.util.function.Consumer<Boolean> onDecision) {
        super(Component.literal("ModSync Privacy Consent"));
        this.challenge = challenge;
        this.serverAddress = serverAddress;
        this.onDecision = onDecision;
    }

    @Override
    protected void init() {
        int centerX = this.width / 2;
        int bottomY = this.height - 50;

        // Button 1: Leave Server (Left)
        this.addRenderableWidget(Button.builder(Component.literal("Leave Server"), button -> {
            if (this.minecraft != null && this.minecraft.getConnection() != null) {
                this.minecraft.getConnection().getConnection().disconnect(Component.literal("ModSync: Consent required to join this server."));
            }
            this.onDecision.accept(false);
            this.onClose();
        }).bounds(centerX - 110, bottomY, 100, 20).build());

        // Button 2: Agree & Join (Right)
        this.addRenderableWidget(Button.builder(Component.literal("Agree & Join"), button -> {
            this.onDecision.accept(true);
            this.onClose();
        }).bounds(centerX + 10, bottomY, 100, 20).build());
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
            .superExtract(java.lang.invoke.MethodHandles.lookup(), PrivacyScreen.class);

    private void drawContents(GuiGraphicsExtractor extractor) {

        int centerX = this.width / 2;
        int topY = 40;

        // Title
        extractor.centeredText(this.font, Component.literal("ModSync Privacy Notice").withStyle(
                net.minecraft.ChatFormatting.BOLD, net.minecraft.ChatFormatting.GOLD), centerX, topY, 0xFFFFFFFF);

        topY += 30;

        // Consent Message
        String[] lines = {
                "This server (§6" + serverAddress + "§r) uses §bModSync§r.",
                "By joining, you agree to share the following with the server:",
                " ",
                "§e• List and Download installed Mods & Resource Packs§r",
                "§e• Share screenshots (when requested by admins)§r",
                " ",
                "§7Note: This plugin uses its own screenshot feature. It can§r",
                "§7only capture the game's screen and nothing more, unless§r",
                "§7the code is modified by a 3rd party.§r",
                " ",
                "Do you wish to proceed and allow this communication?"
        };

        for (String line : lines) {
            extractor.centeredText(this.font, Component.literal(line), centerX, topY, 0xFFFFFFFF);
            topY += 12;
        }
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false; // Force a decision
    }
}
