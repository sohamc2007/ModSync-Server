package com.darkyoddha.modsync.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Shown when the server reports missing required mods or installed banned mods.
 *
 * Required mods are never sent by the server. The player gets a Modrinth or
 * CurseForge link per mod; ModSync watches the Downloads folder and moves a
 * downloaded jar into the mods folder only if its SHA-512 matches the server's
 * copy (see RequiredModInstaller).
 */
public class AdjustModsScreen extends Screen {

    public static class MissingMod {
        public final String modId;
        public final String title;
        public final String url; // "" when the server has no allowed link
        public final String sha512; // "" when the server sent no hash (e.g. older server)
        public final long fileSize; // bytes
        public volatile boolean installed = false;
        public volatile String status = "";

        public MissingMod(String modId, String title, String url, String sha512, long fileSize) {
            this.modId = modId;
            this.title = title;
            this.url = LinkPolicy.isAllowed(url) ? url : "";
            this.sha512 = sha512 != null && sha512.matches("[0-9a-fA-F]{128}") ? sha512 : "";
            this.fileSize = fileSize;
        }

        public boolean hasLink() {
            return !url.isEmpty();
        }

        /** True if ModSync can verify and install the downloaded file by itself. */
        public boolean canAutoInstall() {
            return hasLink() && !sha512.isEmpty();
        }
    }

    public static class BannedMod {
        public final String clientModId;
        public final String bannedModId;
        public final double similarity;
        public boolean disabled = false;
        public String status = "Pending";

        public BannedMod(String clientModId, String bannedModId, double similarity) {
            this.clientModId = clientModId;
            this.bannedModId = bannedModId;
            this.similarity = similarity;
        }
    }

    public static class FileMoveTask {
        public final File source;
        public final File dest;

        public FileMoveTask(File source, File dest) {
            this.source = source;
            this.dest = dest;
        }
    }

    private static final List<FileMoveTask> queuedMoves = new java.util.concurrent.CopyOnWriteArrayList<>();

    static {
        // Jars that are locked by the running game (Windows) are moved by a small script after the game exits
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (queuedMoves.isEmpty()) {
                return;
            }
            try {
                long pid = ProcessHandle.current().pid();
                boolean isWindows = System.getProperty("os.name").toLowerCase().contains("win");
                File gameDir = Platform.get().gameDir().toFile();

                if (isWindows) {
                    File batchFile = new File(gameDir, "modsync-cleanup.bat");
                    StringBuilder script = new StringBuilder();
                    script.append("@echo off\r\n");
                    script.append(":loop\r\n");
                    script.append("tasklist /fi \"pid eq ").append(pid).append("\" 2>NUL | findstr /i \"").append(pid)
                            .append("\" >NUL\r\n");
                    script.append("if %errorlevel% equ 0 (\r\n");
                    script.append("    timeout /t 1 /nobreak >nul\r\n");
                    script.append("    goto loop\r\n");
                    script.append(")\r\n");
                    for (FileMoveTask task : queuedMoves) {
                        script.append("move /y \"").append(task.source.getAbsolutePath()).append("\" \"")
                                .append(task.dest.getAbsolutePath()).append("\"\r\n");
                    }
                    script.append("del \"%~f0\"\r\n");

                    Files.writeString(batchFile.toPath(), script.toString());

                    new ProcessBuilder("cmd.exe", "/c", batchFile.getAbsolutePath())
                            .directory(gameDir)
                            .start();
                } else {
                    File shFile = new File(gameDir, "modsync-cleanup.sh");
                    StringBuilder script = new StringBuilder();
                    script.append("#!/bin/sh\n");
                    script.append("while kill -0 ").append(pid).append(" 2>/dev/null; do\n");
                    script.append("    sleep 1\n");
                    script.append("done\n");
                    for (FileMoveTask task : queuedMoves) {
                        script.append("mv -f \"").append(task.source.getAbsolutePath()).append("\" \"")
                                .append(task.dest.getAbsolutePath()).append("\"\n");
                    }
                    script.append("rm -f \"$0\"\n");

                    Files.writeString(shFile.toPath(), script.toString());
                    shFile.setExecutable(true);

                    new ProcessBuilder("/bin/sh", shFile.getAbsolutePath())
                            .directory(gameDir)
                            .start();
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        }, "ModSync-Cleanup-Hook"));
    }

    public enum State {
        DECISION, // nothing done yet
        WAITING, // links opened, watching Downloads
        COMPLETE, // everything installed / disabled, restart needed
        ERROR
    }

    private static final int ROW_HEIGHT = 22;
    private static final int LIST_TOP = 48;

    private final List<MissingMod> missingMods;
    private final List<BannedMod> bannedMods;
    private final RequiredModInstaller installer;
    private volatile State state = State.DECISION;
    private boolean bannedProcessed = false;
    private volatile String infoText = "";
    private String errorText = "";
    private double scrollAmount = 0;

    public AdjustModsScreen(List<MissingMod> missingMods, List<BannedMod> bannedMods) {
        super(Component.literal("ModSync Setup Required"));
        this.missingMods = missingMods;
        this.bannedMods = bannedMods;
        this.installer = new RequiredModInstaller(missingMods, msg -> infoText = msg, this::onInstallerUpdate);
        this.bannedProcessed = bannedMods.isEmpty();
        for (MissingMod mod : missingMods) {
            if (!mod.hasLink()) {
                mod.status = "§cNo download link - ask the server admin";
            } else if (!mod.canAutoInstall()) {
                // Only the mod's page (e.g. the server has no jar for this loader): the player picks the file
                mod.status = "§eOpen the page and install the right version yourself";
            } else {
                mod.status = "";
            }
        }
    }

    // ------------------------------------------------------------------ layout

    private int listBottom() {
        return this.height - 80;
    }

    private int contentHeight() {
        int h = 0;
        if (!missingMods.isEmpty()) {
            h += 12 + missingMods.size() * ROW_HEIGHT + 6;
        }
        if (!bannedMods.isEmpty()) {
            h += 12 + bannedMods.size() * 11 + 6;
        }
        return h;
    }

    private int maxScroll() {
        return Math.max(0, contentHeight() - (listBottom() - LIST_TOP));
    }

    @Override
    protected void init() {
        this.clearWidgets();
        int centerX = this.width / 2;
        int bottomY = this.height - 30;

        // One "Open" button per missing mod, placed on its row
        int y = LIST_TOP + (int) scrollAmount + 12;
        for (MissingMod mod : missingMods) {
            int rowY = y;
            y += ROW_HEIGHT;
            if (!mod.hasLink()) {
                continue;
            }
            Button open = this.addRenderableWidget(Button.builder(Component.literal("Open"), b -> openLink(mod))
                    .bounds(centerX + 110, rowY, 50, 18).build());
            ScreenCompat.setVisible(open, rowY >= LIST_TOP && rowY + 18 <= listBottom());
            open.active = !mod.installed;
        }

        switch (state) {
            case DECISION -> {
                this.addRenderableWidget(Button.builder(Component.literal("Disconnect"), b -> disconnectFromServer())
                        .bounds(centerX - 110, bottomY, 100, 20).build());
                Button auto = this.addRenderableWidget(
                        Button.builder(Component.literal("Auto Adjust"), b -> startAdjustment())
                                .bounds(centerX + 10, bottomY, 100, 20).build());
                auto.active = !bannedMods.isEmpty() || missingMods.stream().anyMatch(MissingMod::hasLink);
            }
            case WAITING -> {
                this.addRenderableWidget(Button.builder(Component.literal("Open Downloads"),
                        b -> ModClient.openPath(DownloadsFolder.primary().toPath()))
                        .bounds(centerX - 155, bottomY, 100, 20).build());
                this.addRenderableWidget(Button.builder(Component.literal("Open mods folder"),
                        b -> ModClient.openPath(modsDir()))
                        .bounds(centerX - 50, bottomY, 100, 20).build());
                this.addRenderableWidget(Button.builder(Component.literal("Quit Game"),
                        b -> Minecraft.getInstance().stop())
                        .bounds(centerX + 55, bottomY, 100, 20).build());
            }
            case COMPLETE -> this.addRenderableWidget(Button.builder(Component.literal("Quit Game"),
                    b -> Minecraft.getInstance().stop()).bounds(centerX - 50, bottomY, 100, 20).build());
            case ERROR -> this.addRenderableWidget(Button.builder(Component.literal("Disconnect"),
                    b -> disconnectFromServer()).bounds(centerX - 50, bottomY, 100, 20).build());
        }
    }

    // ------------------------------------------------------------------ actions

    private void openLink(MissingMod mod) {
        if (!mod.hasLink()) {
            return;
        }
        ModClient.openUri(URI.create(mod.url));
        if (mod.canAutoInstall() && !mod.installed) {
            mod.status = "§eWaiting for the download...";
            installer.start();
        }
    }

    private void startAdjustment() {
        // 1. Disable banned mods
        List<String> failed = new ArrayList<>();
        for (BannedMod mod : bannedMods) {
            String result = disableInstalledJar(mod.clientModId);
            switch (result) {
                case "DISABLED" -> {
                    mod.disabled = true;
                    mod.status = "Disabled";
                }
                case "QUEUED" -> {
                    mod.disabled = true;
                    mod.status = "Queued (Restart Required)";
                }
                default -> {
                    mod.status = "Failed (Locked)";
                    failed.add(mod.clientModId);
                }
            }
        }
        bannedProcessed = true;
        if (!failed.isEmpty()) {
            fail("Could not automatically move these banned mods:\n" + String.join(", ", failed)
                    + "\nPlease delete them manually.");
            return;
        }

        // 2. Open every download page and watch the Downloads folder
        for (MissingMod mod : missingMods) {
            if (mod.hasLink() && !mod.installed) {
                openLink(mod);
            }
        }
        state = State.WAITING;
        if (isEverythingDone()) {
            state = State.COMPLETE;
        }
        rebuildWidgets();
    }

    private void onInstallerUpdate() {
        Minecraft.getInstance().execute(() -> {
            if (state != State.ERROR && bannedProcessed && isEverythingDone()) {
                state = State.COMPLETE;
            }
            rebuildWidgets();
        });
    }

    private boolean isEverythingDone() {
        for (MissingMod mod : missingMods) {
            if (!mod.installed) {
                return false;
            }
        }
        return true;
    }

    private void fail(String reason) {
        state = State.ERROR;
        errorText = reason;
        rebuildWidgets();
    }

    private void disconnectFromServer() {
        if (this.minecraft != null && this.minecraft.getConnection() != null) {
            this.minecraft.getConnection().getConnection()
                    .disconnect(Component.literal("Verification failed. Missing or banned mods."));
        }
        this.onClose();
    }

    @Override
    public void removed() {
        installer.stop();
        super.removed();
    }

    private static Path modsDir() {
        return Platform.get().gameDir().resolve("mods");
    }

    /**
     * Moves the jar of an installed mod to "mods/modsync temp disabled".
     * Only jars directly loaded from the mods folder are touched.
     *
     * @return "NONE" (not installed as a jar), "DISABLED", "QUEUED" (moved after exit) or "FAILED"
     */
    static String disableInstalledJar(String modId) {
        try {
            Optional<Platform.ModInfo> mc = Platform.get().mod(modId);
            if (mc.isEmpty() || !mc.get().directJar()) {
                return "NONE";
            }
            File jarFile = mc.get().path().toFile();
            Path mods = modsDir().toAbsolutePath().normalize();
            if (!jarFile.isFile() || !jarFile.toPath().toAbsolutePath().normalize().startsWith(mods)) {
                return "NONE";
            }
            File disabledDir = mods.resolve("modsync temp disabled").toFile();
            disabledDir.mkdirs();
            File destFile = new File(disabledDir, jarFile.getName());

            if (jarFile.renameTo(destFile)) {
                return "DISABLED";
            }
            try {
                Files.move(jarFile.toPath(), destFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
                return "DISABLED";
            } catch (IOException e) {
                queuedMoves.add(new FileMoveTask(jarFile, destFile));
                return "QUEUED";
            }
        } catch (Exception e) {
            e.printStackTrace();
            return "FAILED";
        }
    }

    // ------------------------------------------------------------------ input & rendering

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        double before = scrollAmount;
        scrollAmount = Math.max(-maxScroll(), Math.min(0, scrollAmount + scrollY * 20.0));
        if (scrollAmount != before) {
            rebuildWidgets();
        }
        return true;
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
            .superExtract(java.lang.invoke.MethodHandles.lookup(), AdjustModsScreen.class);

    private void drawContents(GuiGraphicsExtractor extractor) {
        int centerX = this.width / 2;

        if (state == State.ERROR) {
            int centerY = this.height / 2;
            extractor.centeredText(this.font, Component.literal("Adjustment Failed").withStyle(
                    net.minecraft.ChatFormatting.BOLD, net.minecraft.ChatFormatting.RED), centerX, centerY - 40,
                    0xFFFFFFFF);
            int errorY = centerY - 15;
            for (String line : errorText.split("\n")) {
                extractor.centeredText(this.font, "§c" + line, centerX, errorY, 0xFFFFFFFF);
                errorY += 12;
            }
            return;
        }

        String title = switch (state) {
            case DECISION -> "§c§lModSync Verification Failed";
            case WAITING -> "§6§lInstalling Required Mods";
            default -> "§a§lAdjustments Complete";
        };
        extractor.centeredText(this.font, title, centerX, 15, 0xFFFFFFFF);
        extractor.centeredText(this.font, state == State.DECISION
                ? "Your client setup does not match this server's rules:"
                : "Download each mod in your browser. ModSync moves it into your mods folder.",
                centerX, 30, 0xFFE0E0E0);

        // Scrollable list
        int left = centerX - 160;
        int y = LIST_TOP + (int) scrollAmount;
        if (!missingMods.isEmpty()) {
            drawRow(extractor, "§eRequired mods:", left, y);
            y += 12;
            for (MissingMod mod : missingMods) {
                String name = stripFormatting(mod.title);
                String size = mod.fileSize > 0 ? String.format(" §7(%.1f MB)", mod.fileSize / (1024.0 * 1024.0)) : "";
                drawRow(extractor, (mod.installed ? "§a" : "§f") + "• " + this.font.plainSubstrByWidth(name, 200) + size,
                        left, y + 1);
                if (!mod.status.isEmpty()) {
                    drawRow(extractor, "  " + mod.status, left, y + 11);
                }
                y += ROW_HEIGHT;
            }
            y += 6;
        }
        if (!bannedMods.isEmpty()) {
            drawRow(extractor, "§eBanned mods installed:", left, y);
            y += 12;
            for (BannedMod mod : bannedMods) {
                String detail = bannedProcessed ? mod.status
                        : String.format("will be disabled, similarity %.0f%%", mod.similarity);
                drawRow(extractor, "§c• " + stripFormatting(mod.clientModId) + " §7(" + detail + ")", left, y);
                y += 11;
            }
        }

        // Scrollbar
        int maxScroll = maxScroll();
        if (maxScroll > 0) {
            int areaHeight = listBottom() - LIST_TOP;
            int barHeight = Math.max(10, (int) (areaHeight * (areaHeight / (float) contentHeight())));
            int barY = LIST_TOP + (int) ((-scrollAmount / maxScroll) * (areaHeight - barHeight));
            extractor.fill(centerX + 168, LIST_TOP, centerX + 170, listBottom(), 0x80000000);
            extractor.fill(centerX + 168, barY, centerX + 170, barY + barHeight, 0xFFFFFFFF);
        }

        // Footer text above the buttons
        int footerY = this.height - 70;
        switch (state) {
            case DECISION -> {
                extractor.centeredText(this.font, "§7Click §eOpen§7 to download a mod yourself, or §eAuto Adjust§7 to open",
                        centerX, footerY, 0xFFFFFFFF);
                extractor.centeredText(this.font, "§7every download page and disable banned mods.", centerX,
                        footerY + 10, 0xFFFFFFFF);
            }
            case WAITING -> {
                extractor.centeredText(this.font, "§7Waiting for downloads in: §f" + DownloadsFolder.primary(),
                        centerX, footerY, 0xFFFFFFFF);
                extractor.centeredText(this.font, infoText, centerX, footerY + 10, 0xFFFFFFFF);
            }
            case COMPLETE -> {
                extractor.centeredText(this.font, "§fAll required mods are installed"
                        + (bannedMods.isEmpty() ? "." : " and banned mods were disabled."), centerX, footerY,
                        0xFFFFFFFF);
                extractor.centeredText(this.font, "§7Restart Minecraft to apply the changes.", centerX, footerY + 10,
                        0xFFFFFFFF);
            }
            default -> {
            }
        }
    }

    private void drawRow(GuiGraphicsExtractor extractor, String text, int x, int y) {
        if (y >= LIST_TOP && y + 9 <= listBottom()) {
            extractor.text(this.font, text, x, y, 0xFFFFFFFF);
        }
    }

    /** Names come from the server; strip § codes so they cannot fake colors or statuses. */
    private static String stripFormatting(String s) {
        return s == null ? "" : s.replaceAll("§.?", "");
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false; // Force decision
    }
}
