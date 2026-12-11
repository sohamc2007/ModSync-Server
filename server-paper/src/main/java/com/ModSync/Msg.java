package com.ModSync;

import net.md_5.bungee.api.ChatColor;
import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import net.md_5.bungee.api.chat.hover.content.Text;
import org.bukkit.command.CommandSender;

import java.util.ArrayList;
import java.util.List;

/**
 * Chat message with colors, click and hover, built on the BungeeCord chat API so it works on
 * both Spigot and Paper (Adventure is Paper-only).
 *
 * Parts are sent as children of an empty root, so a click or hover on one part never leaks
 * into the parts after it.
 */
final class Msg {

    private static final class Part {
        final String text;
        final ChatColor color;
        String runCommand;
        String suggestCommand;
        Msg hover;

        Part(String text, ChatColor color) {
            this.text = text;
            this.color = color;
        }
    }

    private final List<Part> parts = new ArrayList<>();

    private Msg() {
    }

    static Msg text(String text, ChatColor color) {
        Msg m = new Msg();
        m.parts.add(new Part(text, color));
        return m;
    }

    static Msg text(String text) {
        return text(text, null);
    }

    Msg append(Msg other) {
        parts.addAll(other.parts);
        return this;
    }

    Msg append(String text, ChatColor color) {
        parts.add(new Part(text, color));
        return this;
    }

    /** Runs the command when any part added so far is clicked. */
    Msg click(String command) {
        parts.forEach(p -> p.runCommand = command);
        return this;
    }

    /** Puts the command into the chat box when any part added so far is clicked. */
    Msg suggest(String command) {
        parts.forEach(p -> p.suggestCommand = command);
        return this;
    }

    /** Shows the text when hovering any part added so far. */
    Msg hover(Msg hoverText) {
        parts.forEach(p -> p.hover = hoverText);
        return this;
    }

    Msg hover(String hoverText) {
        return hover(text(hoverText));
    }

    static Msg join(List<Msg> items, Msg separator) {
        Msg out = new Msg();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                out.parts.addAll(separator.parts);
            }
            out.parts.addAll(items.get(i).parts);
        }
        return out;
    }

    BaseComponent build() {
        TextComponent root = new TextComponent("");
        for (Part p : parts) {
            TextComponent t = new TextComponent(p.text);
            if (p.color != null) {
                t.setColor(p.color);
            }
            if (p.runCommand != null) {
                t.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, p.runCommand));
            } else if (p.suggestCommand != null) {
                t.setClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, p.suggestCommand));
            }
            if (p.hover != null) {
                t.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new Text(new BaseComponent[] { p.hover.build() })));
            }
            root.addExtra(t);
        }
        return root;
    }

    static void to(CommandSender sender, Msg msg) {
        msg.send(sender);
    }

    void send(CommandSender sender) {
        sender.spigot().sendMessage(build());
    }
}
