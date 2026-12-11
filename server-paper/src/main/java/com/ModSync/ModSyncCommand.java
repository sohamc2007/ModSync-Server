package com.ModSync;

import net.md_5.bungee.api.ChatColor;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * /modsync as a plain Bukkit command, so it works on Spigot and Paper. Tab completion shows only
 * the subcommands the player may use and only the values that fit what was typed; a wrong or
 * incomplete command prints the usage of that subcommand.
 *
 * Every subcommand needs modsync.command.<name> (groups modsync.moderator / modsync.admin in
 * plugin.yml).
 */
public class ModSyncCommand implements TabExecutor {

    /** name, arguments, description, permission - shown by "/modsync" and used for usage messages. */
    private record Sub(String name, String args, String description, String permission) {
    }

    private static final List<Sub> SUBS = List.of(
            new Sub("modlist", "<player>", "Show a player's mods (click one to download a copy)", "modsync.command.modlist"),
            new Sub("packlist", "<player>", "Show a player's resource packs (click one to download a copy)", "modsync.command.packlist"),
            new Sub("dump", "<player> <mod|pack> <name>", "Download a copy of one of a player's mods or packs", null),
            new Sub("screenshot", "<player>", "Take a screenshot of a player's game", "modsync.command.screenshot"),
            new Sub("review", "[all | player <name>]", "Review suspicious code (Block / Ignore buttons)", ThreadRegistry.REVIEW_PERMISSION),
            new Sub("ignore", "<player>", "Let a player skip ModSync verification", "modsync.command.ignore"),
            new Sub("monitor", "<player>", "Verify a previously ignored player again", "modsync.command.monitor"),
            new Sub("reload", "", "Reload config.yml, threads.yml and the mod folders", "modsync.command.reload"),
            new Sub("authreset", "<username>", "Remove a username's auto-auth device link", "modsync.command.authreset"),
            new Sub("bypassauth", "<username>", "Let that username's device join under any username", "modsync.command.bypassauth"),
            new Sub("unbypassauth", "<username>", "Revoke a device's auth bypass", "modsync.command.unbypassauth"));

    private final JavaPlugin plugin;
    private final ConnectionEstablisher connectionEstablisher;
    private final DataManager dataManager;
    private final ModSyncLogger modSyncLogger;
    private final FileTransferManager fileTransferManager;
    private final IntegrityManager integrityManager;
    private final ThreadRegistry threadRegistry;

    public ModSyncCommand(JavaPlugin plugin, ConnectionEstablisher connectionEstablisher, DataManager dataManager,
            ModSyncLogger modSyncLogger, FileTransferManager fileTransferManager, IntegrityManager integrityManager,
            ThreadRegistry threadRegistry) {
        this.plugin = plugin;
        this.connectionEstablisher = connectionEstablisher;
        this.dataManager = dataManager;
        this.modSyncLogger = modSyncLogger;
        this.fileTransferManager = fileTransferManager;
        this.integrityManager = integrityManager;
        this.threadRegistry = threadRegistry;
    }

    // ================================================================ dispatch

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            help(sender);
            return true;
        }
        Sub s = find(args[0]);
        if (s == null) {
            Msg.to(sender, Msg.text("Unknown subcommand '" + args[0] + "'. ", ChatColor.RED)
                    .append(Msg.text("[Show commands]", ChatColor.AQUA).click("/modsync").hover("List the commands you can use")));
            return true;
        }
        if (!allowed(sender, s)) {
            Msg.to(sender, Msg.text("You don't have permission to use /modsync " + s.name + ".", ChatColor.RED));
            return true;
        }
        int n = args.length;
        boolean ok = switch (s.name) {
            case "modlist" -> n == 2 && modlist(sender, args[1]) >= 0;
            case "packlist" -> n == 2 && packlist(sender, args[1]) >= 0;
            case "screenshot" -> n == 2 && screenshot(sender, args[1]) >= 0;
            case "ignore" -> n == 2 && ignore(sender, args[1], true) >= 0;
            case "monitor" -> n == 2 && ignore(sender, args[1], false) >= 0;
            case "authreset" -> n == 2 && authReset(sender, args[1]) >= 0;
            case "bypassauth" -> n == 2 && bypassAuth(sender, args[1], true) >= 0;
            case "unbypassauth" -> n == 2 && bypassAuth(sender, args[1], false) >= 0;
            case "reload" -> n == 1 && reload(sender) >= 0;
            case "dump" -> dispatchDump(sender, args);
            case "review" -> dispatchReview(sender, args);
            default -> false;
        };
        if (!ok) {
            Msg.to(sender, Msg.text("Usage: " + usage(s), ChatColor.RED));
        }
        return true;
    }

    private boolean dispatchDump(CommandSender sender, String[] args) {
        if (args.length < 4) {
            return false;
        }
        String type = args[2].toLowerCase(Locale.ROOT);
        String permission = switch (type) {
            case "mod" -> "modsync.command.modlist";
            case "pack" -> "modsync.command.packlist";
            default -> null;
        };
        if (permission == null) {
            return false;
        }
        if (!sender.hasPermission(permission)) {
            Msg.to(sender, Msg.text("You don't have permission to download a player's " + type + "s.", ChatColor.RED));
            return true;
        }
        String name = String.join(" ", Arrays.copyOfRange(args, 3, args.length));
        dump(sender, args[1], type.toUpperCase(Locale.ROOT), name);
        return true;
    }

    private boolean dispatchReview(CommandSender sender, String[] args) {
        if (args.length == 1) {
            reviewList(sender, null, false);
            return true;
        }
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "all":
                if (args.length != 2) {
                    return false;
                }
                reviewList(sender, null, true);
                return true;
            case "player":
                if (args.length != 3) {
                    return false;
                }
                reviewList(sender, args[2], false);
                return true;
            case "set":
                if (args.length != 4) {
                    return false;
                }
                reviewSet(sender, args[2], args[3]);
                return true;
            default:
                return false;
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return matching(args[0], SUBS.stream().filter(s -> allowed(sender, s)).map(Sub::name).toList());
        }
        Sub s = find(args[0]);
        if (s == null || !allowed(sender, s)) {
            return List.of();
        }
        int n = args.length;
        String last = args[n - 1];
        Collection<String> options = switch (s.name) {
            case "modlist", "packlist", "screenshot" -> n == 2 ? onlinePlayers(sender) : List.of();
            case "ignore" -> n == 2 ? knownPlayers(sender) : List.of();
            case "monitor" -> n == 2 ? dataManager.getIgnoredNames() : List.of();
            case "authreset", "bypassauth", "unbypassauth" -> n == 2 ? dataManager.getRegisteredUsernames() : List.of();
            case "dump" -> dumpOptions(sender, args);
            case "review" -> switch (n) {
                case 2 -> List.of("all", "player", "set");
                case 3 -> args[1].equalsIgnoreCase("player") ? reviewPlayers(sender) : List.of();
                case 4 -> args[1].equalsIgnoreCase("set") ? List.of("block", "ignore", "flagged") : List.of();
                default -> List.<String>of();
            };
            default -> List.<String>of();
        };
        return matching(last, options);
    }

    private Collection<String> dumpOptions(CommandSender sender, String[] args) {
        switch (args.length) {
            case 2:
                return onlinePlayers(sender);
            case 3: {
                List<String> types = new ArrayList<>();
                if (sender.hasPermission("modsync.command.modlist")) {
                    types.add("mod");
                }
                if (sender.hasPermission("modsync.command.packlist")) {
                    types.add("pack");
                }
                return types;
            }
            case 4: {
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    return List.of();
                }
                List<String> list = switch (args[2].toLowerCase(Locale.ROOT)) {
                    case "mod" -> sender.hasPermission("modsync.command.modlist")
                            ? connectionEstablisher.getMods(target.getUniqueId()) : null;
                    case "pack" -> sender.hasPermission("modsync.command.packlist")
                            ? allPacks(target.getUniqueId()) : null;
                    default -> null;
                };
                return list == null ? List.of() : list;
            }
            default:
                return List.of();
        }
    }

    /** Only the values that start with what was typed, sorted. */
    private static List<String> matching(String typed, Collection<String> values) {
        String lower = typed.toLowerCase(Locale.ROOT);
        TreeSet<String> sorted = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        values.stream().filter(v -> v != null && v.toLowerCase(Locale.ROOT).startsWith(lower)).forEach(sorted::add);
        return new ArrayList<>(sorted);
    }

    private static Sub find(String name) {
        return SUBS.stream().filter(x -> x.name.equalsIgnoreCase(name)).findFirst().orElse(null);
    }

    private static boolean allowed(CommandSender sender, Sub s) {
        if (s.permission == null) { // dump: needs modlist or packlist
            return sender.hasPermission("modsync.command.modlist") || sender.hasPermission("modsync.command.packlist");
        }
        return sender.hasPermission(s.permission);
    }

    private static String usage(Sub s) {
        return "/modsync " + s.name + (s.args.isEmpty() ? "" : " " + s.args);
    }

    // ================================================================ suggestions

    private Collection<String> onlinePlayers(CommandSender sender) {
        return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
    }

    private Collection<String> knownPlayers(CommandSender sender) {
        List<String> names = new ArrayList<>(onlinePlayers(sender));
        names.addAll(dataManager.getRegisteredUsernames());
        return names;
    }

    private Collection<String> reviewPlayers(CommandSender sender) {
        TreeSet<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        threadRegistry.entries().forEach(e -> names.addAll(e.players));
        return names;
    }

    private List<String> allPacks(UUID uuid) {
        List<String> out = new ArrayList<>();
        if (connectionEstablisher.getPacks(uuid) != null) {
            out.addAll(connectionEstablisher.getPacks(uuid));
        }
        if (connectionEstablisher.getInactivePacks(uuid) != null) {
            out.addAll(connectionEstablisher.getInactivePacks(uuid));
        }
        out.removeIf(p -> p.isEmpty() || p.equals("vanilla") || p.equals("fabric") || p.startsWith("fabric-"));
        return out;
    }

    // ================================================================ help

    private int help(CommandSender sender) {
        Msg.to(sender, Msg.text("ModSync commands", ChatColor.AQUA)
                .append(Msg.text(" (click one to type it)", ChatColor.GRAY)));
        for (Sub s : SUBS) {
            if (!allowed(sender, s)) {
                continue;
            }
            Msg.to(sender, Msg.text(" " + usage(s), ChatColor.YELLOW)
                    .suggest("/modsync " + s.name + (s.args.isEmpty() ? "" : " "))
                    .hover(s.description)
                    .append(Msg.text(" - " + s.description, ChatColor.GRAY)));
        }
        return 1;
    }

    // ================================================================ moderator commands

    private Player online(CommandSender sender, String name) {
        Player p = Bukkit.getPlayerExact(name);
        if (p == null) {
            Msg.to(sender, Msg.text("Player " + name + " is not online.", ChatColor.RED));
        }
        return p;
    }

    private int modlist(CommandSender sender, String playerName) {
        Player target = online(sender, playerName);
        if (target == null) {
            return 0;
        }
        List<String> mods = connectionEstablisher.getMods(target.getUniqueId());
        if (mods == null) {
            Msg.to(sender, Msg.text("No mod data yet for " + target.getName() + ".", ChatColor.RED));
            return 0;
        }
        Msg.to(sender, ThreadRegistry.prefix().append(Msg.text(target.getName() + "'s mods"
                + (sender instanceof Player ? " (click one to download a copy):" : ":"), ChatColor.GREEN)));
        Msg.to(sender, fileList(target, "mod", getDisplayMods(mods), ChatColor.WHITE));
        return 1;
    }

    private int packlist(CommandSender sender, String playerName) {
        Player target = online(sender, playerName);
        if (target == null) {
            return 0;
        }
        List<String> active = connectionEstablisher.getPacks(target.getUniqueId());
        List<String> inactive = connectionEstablisher.getInactivePacks(target.getUniqueId());
        if (active == null) {
            Msg.to(sender, Msg.text("No resource pack data yet for " + target.getName() + ".", ChatColor.RED));
            return 0;
        }
        List<String> shownActive = active.stream()
                .filter(p -> !p.equals("vanilla") && !p.equals("fabric") && !p.startsWith("fabric-")).toList();
        Msg.to(sender, ThreadRegistry.prefix().append(Msg.text(target.getName() + "'s resource packs"
                + (sender instanceof Player ? " (click one to download a copy):" : ":"), ChatColor.YELLOW)));
        Msg.to(sender, Msg.text("Active: ", ChatColor.GREEN)
                .append(fileList(target, "pack", shownActive, ChatColor.WHITE)));
        if (inactive != null && inactive.stream().anyMatch(p -> !p.isEmpty())) {
            Msg.to(sender, Msg.text("In folder, not active: ", ChatColor.RED)
                    .append(fileList(target, "pack", inactive.stream().filter(p -> !p.isEmpty()).toList(),
                            ChatColor.GRAY)));
        }
        return 1;
    }

    /** Comma separated names; each one runs /modsync dump when clicked. */
    private Msg fileList(Player target, String type, List<String> ids, ChatColor color) {
        if (ids.isEmpty()) {
            return Msg.text("(none)", ChatColor.GRAY);
        }
        List<Msg> parts = ids.stream().map(id -> Msg.text(decode(id), color)
                .click("/modsync dump " + target.getName() + " " + type + " " + id)
                .hover("Click to download a copy"))
                .toList();
        return Msg.join(parts, Msg.text(", ", ChatColor.GRAY));
    }

    private int dump(CommandSender sender, String playerName, String type, String name) {
        Player target = online(sender, playerName);
        if (target == null) {
            return 0;
        }
        String id = name.trim();
        boolean force = id.endsWith(" confirm");
        if (force) {
            id = id.substring(0, id.length() - " confirm".length()).trim();
        }
        fileTransferManager.requestFile(target, type, id, sender, force);
        Msg.to(sender, ThreadRegistry.prefix().append(Msg.text("Requesting " + type.toLowerCase(Locale.ROOT)
                + " " + decode(id) + " from " + target.getName() + "...", ChatColor.GREEN)));
        modSyncLogger.log(sender.getName() + " requested a copy of " + type + ":" + decode(id) + " from "
                + target.getName() + (force ? " (confirmed)" : ""));
        return 1;
    }

    private int screenshot(CommandSender sender, String playerName) {
        Player target = online(sender, playerName);
        if (target == null) {
            return 0;
        }
        fileTransferManager.requestFile(target, "SCREENSHOT", "0", sender, false);
        Msg.to(sender, ThreadRegistry.prefix().append(
                Msg.text("Requesting a screenshot from " + target.getName() + "...", ChatColor.GREEN)));
        modSyncLogger.log(sender.getName() + " requested a screenshot from " + target.getName());
        return 1;
    }

    private int ignore(CommandSender sender, String name, boolean ignore) {
        Player online = Bukkit.getPlayerExact(name);
        UUID uuid = online != null ? online.getUniqueId() : Bukkit.getOfflinePlayer(name).getUniqueId();
        if (ignore) {
            dataManager.addIgnored(uuid, name);
            Msg.to(sender, Msg.text(name + " is now ignored by ModSync (skips verification).", ChatColor.GREEN));
            modSyncLogger.log(sender.getName() + " added " + name + " to the ignored list.");
        } else {
            dataManager.removeIgnored(uuid);
            Msg.to(sender, Msg.text(name + " is verified by ModSync again from the next join.", ChatColor.GREEN));
            modSyncLogger.log(sender.getName() + " removed " + name + " from the ignored list.");
        }
        return 1;
    }

    // ================================================================ review

    private static final int REVIEW_PAGE = 10;

    /** Lists flagged entries (all = every entry; player = only that player's). */
    private int reviewList(CommandSender sender, String player, boolean all) {
        if (threadRegistry.isFileBroken()) {
            Msg.to(sender, Msg.text(threadRegistry.lastError(), ChatColor.RED));
            Msg.to(sender, Msg.text("Showing the last working rules. Fix the file and run /modsync reload.",
                    ChatColor.GRAY));
        }
        Predicate<ThreadRegistry.Entry> filter;
        String title;
        if (player != null) {
            filter = e -> e.action() != ThreadRegistry.Action.IGNORE
                    && e.players.stream().anyMatch(p -> p.equalsIgnoreCase(player));
            title = "Suspicious code from " + player;
        } else if (all) {
            filter = e -> true;
            title = "Everything in threads.yml";
        } else {
            filter = e -> e.action() == ThreadRegistry.Action.FLAGGED && !e.isWildcard();
            title = "Suspicious code waiting for review";
        }
        List<ThreadRegistry.Entry> list = threadRegistry.entries().stream().filter(filter)
                .sorted(Comparator.comparing((ThreadRegistry.Entry e) -> e.lastSeen == null ? "" : e.lastSeen).reversed())
                .toList();

        Msg.to(sender, ThreadRegistry.prefix().append(Msg.text(title + " (" + list.size() + ")",
                ChatColor.YELLOW)));
        if (list.isEmpty()) {
            Msg.to(sender, Msg.text(" Nothing to review.", ChatColor.GRAY));
        }
        for (ThreadRegistry.Entry e : list.subList(0, Math.min(REVIEW_PAGE, list.size()))) {
            Msg.to(sender, reviewLine(sender, e));
        }
        if (list.size() > REVIEW_PAGE) {
            Msg.to(sender, Msg.text(" ...and " + (list.size() - REVIEW_PAGE)
                    + " more. Decide on these first, or edit plugins/ModSync/threads.yml.", ChatColor.GRAY));
        }
        if (!all) {
            Msg.to(sender, ThreadRegistry.button(" [Show everything, including blocked / ignored]",
                    ChatColor.DARK_AQUA, "/modsync review all", Msg.text("Change an earlier decision")));
        }
        return 1;
    }

    private Msg reviewLine(CommandSender sender, ThreadRegistry.Entry e) {
        String shown = e.name().length() > 45 ? "..." + e.name().substring(e.name().length() - 42) : e.name();
        Msg hover = Msg.text(e.name(), ChatColor.WHITE)
                .append(Msg.text("\n"))
                .append(Msg.text(describeType(e.type()), ChatColor.GRAY))
                .append(Msg.text("\n"))
                .append(Msg.text("Players: " + (e.players.isEmpty() ? "-" : String.join(", ", e.players)),
                        ChatColor.GRAY))
                .append(Msg.text("\n"))
                .append(Msg.text("Seen " + e.timesSeen + "x, first " + nz(e.firstSeen) + ", last "
                        + nz(e.lastSeen), ChatColor.GRAY));
        Msg line = Msg.text(" • ", ChatColor.GRAY)
                .append(Msg.text(shown, ChatColor.WHITE).hover(hover))
                .append(Msg.text(" (" + e.type() + ") ", ChatColor.GRAY));
        if (e.action() != ThreadRegistry.Action.FLAGGED) {
            line = line.append(Msg.text(e.action().yaml() + " ", actionColor(e.action())));
        }
        for (ThreadRegistry.Action a : ThreadRegistry.Action.values()) {
            if (a == e.action()) {
                continue;
            }
            String label = switch (a) {
                case BLOCK -> "[Block]";
                case IGNORE -> "[Ignore]";
                case FLAGGED -> "[Back to flagged]";
            };
            String help = switch (a) {
                case BLOCK -> "Kick anyone who has this. Players online with it are kicked now.";
                case IGNORE -> "Allow it and never report it again.";
                case FLAGGED -> "Back to flagged (only reported).";
            };
            line = line.append(ThreadRegistry.button(label, actionColor(a),
                    "/modsync review set " + e.id() + " " + a.yaml(), Msg.text(help))).append(Msg.text(" "));
        }
        if (!ThreadRegistry.canClick(sender)) {
            line = line.append(Msg.text("id " + e.id(), ChatColor.DARK_GRAY));
        }
        return line;
    }

    private int reviewSet(CommandSender sender, String id, String actionName) {
        ThreadRegistry.Entry entry = threadRegistry.byId(id);
        ThreadRegistry.Action action = ThreadRegistry.Action.parse(actionName);
        if (entry == null) {
            Msg.to(sender, Msg.text("That entry no longer exists (threads.yml was edited?). Run /modsync review again.",
                    ChatColor.RED));
            return 0;
        }
        if (action == null) {
            Msg.to(sender, Msg.text("Action must be block, ignore or flagged.", ChatColor.RED));
            return 0;
        }
        ThreadRegistry.Action previous = entry.action();
        if (previous == action) {
            Msg.to(sender, Msg.text("'" + entry.name() + "' is already " + action.yaml() + ".", ChatColor.GRAY));
            return 1;
        }

        Map<UUID, Boolean> before = threadRegistry.blockedSnapshot();
        threadRegistry.setAction(entry, action);
        List<String> kicked = threadRegistry.kickNewlyBlocked(before, connectionEstablisher::kickForCheat);
        modSyncLogger.log(sender.getName() + " set '" + entry.name() + "' to " + action.yaml() + " (was "
                + previous.yaml() + ")" + (kicked.isEmpty() ? "" : ", kicked " + String.join(", ", kicked)));

        Msg msg = ThreadRegistry.prefix()
                .append(Msg.text(entry.name() + " ", ChatColor.WHITE))
                .append(Msg.text("is now ", ChatColor.GRAY))
                .append(Msg.text(action.yaml(), actionColor(action)))
                .append(Msg.text(". ", ChatColor.GRAY));
        if (!kicked.isEmpty()) {
            msg = msg.append(Msg.text("Kicked: " + String.join(", ", kicked) + ". ", ChatColor.YELLOW));
        }
        msg = msg.append(ThreadRegistry.button("[Undo]", ChatColor.AQUA,
                "/modsync review set " + entry.id() + " " + previous.yaml(),
                Msg.text("Set it back to " + previous.yaml())));
        Msg.to(sender, msg);
        if (threadRegistry.isFileBroken()) {
            Msg.to(sender, Msg.text("threads.yml has an error, so this is saved once the file is fixed "
                    + "and /modsync reload is run.", ChatColor.GOLD));
        }
        return 1;
    }

    private static String describeType(String type) {
        return switch (type == null ? "" : type) {
            case "UNKNOWN" -> "Code from a jar ModSync didn't expect (often a launcher or a library)";
            case "AGENT" -> "A -javaagent on the game's launch command (some launchers add one)";
            case "RULE" -> "Rule moved from config.yml";
            default -> type;
        };
    }

    private static ChatColor actionColor(ThreadRegistry.Action a) {
        return switch (a) {
            case BLOCK -> ChatColor.RED;
            case IGNORE -> ChatColor.GREEN;
            case FLAGGED -> ChatColor.YELLOW;
        };
    }

    private static String nz(String s) {
        return s == null ? "-" : s;
    }

    // ================================================================ admin commands

    private int reload(CommandSender sender) {
        Map<UUID, Boolean> before = threadRegistry.blockedSnapshot();
        plugin.reloadConfig();
        integrityManager.load();
        ThreadRegistry.LoadResult result = threadRegistry.load();

        if (result.ok()) {
            Msg.to(sender, Msg.text("ModSync reloaded: config.yml, threads.yml and the mod folders.",
                    ChatColor.GREEN));
        } else {
            Msg.to(sender, Msg.text("config.yml and the mod folders reloaded, but:", ChatColor.GOLD));
            Msg.to(sender, Msg.text(result.error(), ChatColor.RED));
            Msg.to(sender, Msg.text("The last working threads.yml rules are still used. Fix the file and "
                    + "run /modsync reload again.", ChatColor.GRAY));
            if (sender instanceof Player) {
                plugin.getLogger().warning(result.error());
            }
        }
        for (String w : result.warnings()) {
            Msg.to(sender, Msg.text(w, ChatColor.GOLD));
            if (sender instanceof Player) {
                plugin.getLogger().warning(w);
            }
        }

        List<String> kicked = threadRegistry.kickNewlyBlocked(before, connectionEstablisher::kickForCheat);
        if (!kicked.isEmpty()) {
            Msg.to(sender, Msg.text("Kicked (their code is now set to block): " + String.join(", ", kicked),
                    ChatColor.YELLOW));
        }
        return 1;
    }

    private int authReset(CommandSender sender, String username) {
        if (dataManager.resetAuth(username)) {
            Msg.to(sender, Msg.text("Auto-auth data for " + username + " was reset.", ChatColor.GREEN));
            modSyncLogger.log(sender.getName() + " reset auth data for " + username);
        } else {
            Msg.to(sender, Msg.text("No auto-auth data found for " + username + ".", ChatColor.RED));
        }
        return 1;
    }

    private int bypassAuth(CommandSender sender, String username, boolean enable) {
        if (enable) {
            String instanceId = dataManager.enableAuthBypass(username);
            if (instanceId == null) {
                Msg.to(sender, Msg.text("No registered device for '" + username
                        + "'. The player must have joined once with auto-auth on.", ChatColor.RED));
                return 0;
            }
            Msg.to(sender, ThreadRegistry.prefix().append(Msg.text("Auth bypass enabled for " + username + ".",
                    ChatColor.GREEN)));
            Msg.to(sender, Msg.text("The device linked to this username may now join under any username,"
                    + " skipping auto-auth.", ChatColor.GRAY));
            Msg.to(sender, Msg.text("Device ID: " + instanceId, ChatColor.DARK_GRAY));
            modSyncLogger.log(sender.getName() + " enabled auth bypass for " + username + " (device " + instanceId + ")");
        } else {
            if (!dataManager.disableAuthBypass(username)) {
                Msg.to(sender, Msg.text("No registered device for '" + username + "'.", ChatColor.RED));
                return 0;
            }
            Msg.to(sender, ThreadRegistry.prefix().append(Msg.text("Auth bypass revoked for " + username
                    + ". The device must pass normal auto-auth again.", ChatColor.GREEN)));
            modSyncLogger.log(sender.getName() + " disabled auth bypass for " + username);
        }
        return 1;
    }

    // ================================================================ helpers

    private List<String> getDisplayMods(List<String> mods) {
        List<String> filtered = mods.stream().filter(mod -> !shouldHideMod(mod)).sorted().collect(Collectors.toList());
        List<String> result = new ArrayList<>();
        for (String mod : filtered) {
            boolean redundant = false;
            for (String other : filtered) {
                if (mod.equals(other)) {
                    continue;
                }
                // "<mod>_api", "<mod>-core" etc. of a listed mod: hide the sub-mod
                if (mod.startsWith(other + "_") || mod.startsWith(other + "-")) {
                    String lower = mod.toLowerCase(Locale.ROOT);
                    if (lower.matches(".*[-_](api|runtime|lib|core|fabric)$")) {
                        redundant = true;
                        break;
                    }
                }
            }
            if (!redundant) {
                result.add(mod);
            }
        }
        return result;
    }

    private boolean shouldHideMod(String id) {
        if (id.equals("fabric-api")) {
            return false;
        }
        if (id.startsWith("fabric-") || id.equals("fabricloader") || id.equals("java") || id.equals("minecraft")) {
            return true;
        }
        // Library ids generated from Maven coordinates
        if (id.matches("^(org|com|io|net)[._].*")) {
            return true;
        }
        return id.length() > 25 && id.chars().filter(c -> c == '_').count() >= 2;
    }

    private static String decode(String encoded) {
        try {
            return URLDecoder.decode(encoded, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return encoded;
        }
    }
}
