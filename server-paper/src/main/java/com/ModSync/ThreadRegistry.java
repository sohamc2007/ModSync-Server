package com.ModSync;

import net.md_5.bungee.api.ChatColor;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * plugins/ModSync/threads.yml: every piece of unexpected code a client reported, with an action
 * the admin picks: flagged (log + tell moderators), block (kick) or ignore (never report).
 *
 * New entries are added at the bottom of the file and changed values are patched line by line,
 * so admins' comments and ordering survive. While the file has a syntax error ModSync never
 * writes to it; changes wait in memory until /modsync reload loads it again.
 */
public class ThreadRegistry {

    public enum Action {
        FLAGGED, BLOCK, IGNORE;

        String yaml() {
            return name().toLowerCase(Locale.ROOT);
        }

        static Action parse(Object value) {
            if (value == null) {
                return null;
            }
            return switch (value.toString().trim().toLowerCase(Locale.ROOT)) {
                case "flagged", "flag" -> FLAGGED;
                case "block", "blocked" -> BLOCK;
                case "ignore", "ignored" -> IGNORE;
                default -> null;
            };
        }
    }

    public static final class Entry {
        final String name;
        Action action;
        String type;
        final LinkedHashSet<String> players = new LinkedHashSet<>();
        String firstSeen;
        String lastSeen;
        int timesSeen;
        /** Keys whose value changed in memory and still has to be written to the file. */
        final Set<String> dirty = new HashSet<>();

        Entry(String name) {
            this.name = name;
        }

        public String name() {
            return name;
        }

        public Action action() {
            return action;
        }

        public String type() {
            return type;
        }

        boolean isWildcard() {
            return name.endsWith("*");
        }

        boolean matches(String reported) {
            return isWildcard() ? reported.startsWith(name.substring(0, name.length() - 1)) : reported.equals(name);
        }

        /** Short stable id used by the chat buttons (names are long and can contain anything). */
        public String id() {
            return ThreadRegistry.id(name);
        }
    }

    /** Result of loading threads.yml. */
    public record LoadResult(boolean ok, String error, List<String> warnings) {
    }

    private static final int MAX_PLAYERS_LISTED = 20;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final Pattern YAML_LINE = Pattern.compile("line (\\d+), column (\\d+)");
    public static final String REVIEW_PERMISSION = "modsync.command.review";
    public static final String CALLOUT_PERMISSION = "modsync.callout.suspiciousthread";

    private final JavaPlugin plugin;
    private final ModSyncLogger modSyncLogger;
    private final File file;

    /** Entries as last loaded (plus new ones), in file order. */
    private final List<Entry> entries = new ArrayList<>();
    /** Entries added since the last successful write; appended to the end of the file. */
    private final List<Entry> pending = new ArrayList<>();
    private boolean fileBroken = false;
    private String lastError = null;
    private boolean saveScheduled = false;
    private boolean warnedBrokenOnSave = false;

    /** Names each online player reported this session (for kicking after a rule changes). */
    private final Map<UUID, Set<String>> seenThisSession = new HashMap<>();
    /** Names a moderator was already told about, per player and session. */
    private final Map<UUID, Set<String>> alertedThisSession = new HashMap<>();

    public ThreadRegistry(JavaPlugin plugin, ModSyncLogger modSyncLogger) {
        this.plugin = plugin;
        this.modSyncLogger = modSyncLogger;
        this.file = new File(plugin.getDataFolder(), "threads.yml");
        if (!file.exists()) {
            createWithMigration();
        }
        LoadResult result = load();
        if (!result.ok()) {
            plugin.getLogger().severe(result.error());
        }
        result.warnings().forEach(w -> plugin.getLogger().warning(w));
    }

    // ================================================================ loading

    /** Reads threads.yml. On a syntax error the previous rules stay active. */
    public LoadResult load() {
        List<String> warnings = new ArrayList<>();
        String text;
        try {
            text = Files.readString(file.toPath(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return fail("Could not read threads.yml: " + e.getMessage(), warnings);
        }

        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(text);
        } catch (InvalidConfigurationException e) {
            return fail(describeSyntaxError(e, text), warnings);
        }

        List<?> raw = yaml.getList("threads");
        if (raw == null && yaml.contains("threads") && yaml.get("threads") != null) {
            return fail("threads.yml: 'threads:' must be a list of entries starting with '- name:'.", warnings);
        }
        List<Integer> itemLines = itemStartLines(text.split("\n", -1));

        List<Entry> loaded = new ArrayList<>();
        Set<String> names = new HashSet<>();
        if (raw != null) {
            for (int i = 0; i < raw.size(); i++) {
                String where = i < itemLines.size() && itemLines.size() == raw.size()
                        ? "line " + (itemLines.get(i) + 1)
                        : "entry " + (i + 1);
                if (!(raw.get(i) instanceof Map<?, ?> map)) {
                    warnings.add("threads.yml " + where + ": not an entry (expected '- name: ...'), skipped.");
                    continue;
                }
                Object nameValue = map.get("name");
                if (nameValue == null || nameValue.toString().isBlank()) {
                    warnings.add("threads.yml " + where + ": entry has no 'name', skipped.");
                    continue;
                }
                Entry e = new Entry(nameValue.toString());
                if (!names.add(e.name)) {
                    warnings.add("threads.yml " + where + ": '" + e.name + "' is listed twice, using the first one.");
                    continue;
                }
                e.action = Action.parse(map.get("action"));
                if (e.action == null) {
                    warnings.add("threads.yml " + where + ": action '" + map.get("action") + "' for '" + e.name
                            + "' is not flagged, block or ignore. Treating it as flagged.");
                    e.action = Action.FLAGGED;
                }
                e.type = str(map.get("type"), "UNKNOWN");
                if (map.get("players") instanceof List<?> list) {
                    list.forEach(p -> e.players.add(p.toString()));
                }
                e.firstSeen = str(map.get("first-seen"), null);
                e.lastSeen = str(map.get("last-seen"), null);
                try {
                    e.timesSeen = Integer.parseInt(str(map.get("times-seen"), "0"));
                } catch (NumberFormatException ex) {
                    e.timesSeen = 0;
                }
                loaded.add(e);
            }
        }

        // Keep what was seen while the file couldn't be read / written
        Map<String, Entry> byName = new HashMap<>();
        loaded.forEach(e -> byName.put(e.name, e));
        for (Entry old : entries) {
            Entry now = byName.get(old.name);
            if (now == null) {
                if (pending.contains(old)) {
                    loaded.add(old); // not written yet
                }
                continue;
            }
            if (!old.dirty.isEmpty()) {
                if (old.dirty.contains("action") && old.action != now.action) {
                    now.action = old.action; // a review button click that could not be written yet
                    now.dirty.add("action");
                }
                if (old.timesSeen > now.timesSeen) {
                    now.timesSeen = old.timesSeen;
                    now.dirty.add("times-seen");
                }
                if (old.lastSeen != null && (now.lastSeen == null || old.lastSeen.compareTo(now.lastSeen) > 0)) {
                    now.lastSeen = old.lastSeen;
                    now.dirty.add("last-seen");
                }
                for (String p : old.players) {
                    if (now.players.size() < MAX_PLAYERS_LISTED && now.players.add(p)) {
                        now.dirty.add("players");
                    }
                }
            }
        }
        pending.removeIf(p -> byName.containsKey(p.name));

        entries.clear();
        entries.addAll(loaded);
        fileBroken = false;
        lastError = null;
        warnedBrokenOnSave = false;
        if (!pending.isEmpty() || entries.stream().anyMatch(e -> !e.dirty.isEmpty())) {
            scheduleSave();
        }
        return new LoadResult(true, null, warnings);
    }

    private LoadResult fail(String error, List<String> warnings) {
        fileBroken = true;
        lastError = error;
        return new LoadResult(false, error, warnings);
    }

    /**
     * "threads.yml has an error at line 36: expected ',' or ']' ..." plus the lines involved.
     * SnakeYAML messages alternate unindented explanations ("while parsing a flow sequence",
     * "expected ...") with indented " in 'reader', line N, column M:" marks and code snippets.
     */
    private static String describeSyntaxError(InvalidConfigurationException e, String text) {
        String message = e.getMessage() == null ? "unknown error" : e.getMessage();
        List<String> explanations = new ArrayList<>();
        List<Integer> marks = new ArrayList<>();
        for (String l : message.split("\n")) {
            Matcher m = YAML_LINE.matcher(l);
            if (m.find()) {
                marks.add(Integer.parseInt(m.group(1)));
            } else if (!l.isBlank() && !Character.isWhitespace(l.charAt(0))) {
                explanations.add(l.trim());
            }
        }
        if (marks.isEmpty()) {
            return "threads.yml has a syntax error: " + message.lines().findFirst().orElse(message);
        }
        int problemLine = marks.get(marks.size() - 1);
        String problem = explanations.isEmpty() ? "syntax error" : explanations.get(explanations.size() - 1);
        StringBuilder sb = new StringBuilder("threads.yml has an error at line " + problemLine + ": " + problem);
        if (explanations.size() > 1 && marks.size() > 1) {
            sb.append(" (").append(explanations.get(0)).append(" that starts at line ").append(marks.get(0)).append(")");
        }
        String[] lines = text.split("\n", -1);
        for (int line : new LinkedHashSet<>(marks)) {
            if (line >= 1 && line <= lines.length) {
                sb.append("\n  line ").append(line).append(": ").append(lines[line - 1].strip());
            }
        }
        return sb.toString();
    }

    // ================================================================ rules

    /** The rule for a reported name: an exact entry, else the longest matching "prefix*" entry. */
    public Entry find(String reported) {
        Entry best = null;
        for (Entry e : entries) {
            if (!e.matches(reported)) {
                continue;
            }
            if (!e.isWildcard()) {
                return e;
            }
            if (best == null || e.name.length() > best.name.length()) {
                best = e;
            }
        }
        return best;
    }

    public Action actionFor(String reported) {
        Entry e = find(reported);
        return e == null ? Action.FLAGGED : e.action;
    }

    /**
     * A client reported this code (a level that is only flagged, e.g. UNKNOWN or AGENT).
     * Records it and returns the action to take.
     */
    public Action report(Player player, String name, String type) {
        seenThisSession.computeIfAbsent(player.getUniqueId(), k -> new HashSet<>()).add(name);
        Entry rule = find(name);
        if (rule != null && rule.action == Action.IGNORE) {
            return Action.IGNORE;
        }

        Entry entry = rule != null && !rule.isWildcard() ? rule : null;
        if (entry == null && (rule == null || rule.action == Action.FLAGGED)) {
            entry = new Entry(name);
            entry.action = Action.FLAGGED;
            entry.type = type;
            entry.firstSeen = now();
            entries.add(entry);
            pending.add(entry);
            String msg = "New suspicious code (" + type + ") from " + player.getName() + ": " + name;
            plugin.getLogger().warning(msg);
            modSyncLogger.log(msg);
        }
        if (entry != null) {
            entry.timesSeen++;
            entry.lastSeen = now();
            entry.dirty.add("times-seen");
            entry.dirty.add("last-seen");
            if (entry.players.size() < MAX_PLAYERS_LISTED && entry.players.add(player.getName())) {
                entry.dirty.add("players");
            }
            scheduleSave();
        }
        return rule != null ? rule.action : Action.FLAGGED;
    }

    /** Call after a report: tells moderators about flagged code they haven't been told about this session. */
    public void alertIfNeeded(Player player, List<String> flaggedNames) {
        Set<String> alerted = alertedThisSession.computeIfAbsent(player.getUniqueId(), k -> new HashSet<>());
        List<String> fresh = flaggedNames.stream().filter(alerted::add).toList();
        if (fresh.isEmpty()) {
            return;
        }
        long unreviewed = entries.stream()
                .filter(e -> e.action == Action.FLAGGED && e.players.contains(player.getName())).count();
        Msg msg = prefix()
                .append(Msg.text(player.getName(), ChatColor.WHITE))
                .append(Msg.text(" joined with " + unreviewed + " unreviewed suspicious code entr"
                        + (unreviewed == 1 ? "y" : "ies") + ". ", ChatColor.YELLOW))
                .append(button("[Click to review]", ChatColor.AQUA,
                        "/modsync review player " + player.getName(),
                        Msg.text("Show what " + player.getName() + "'s game loaded,\nwith Block / Ignore buttons")));
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.hasPermission(CALLOUT_PERMISSION)) {
                Msg.to(p, msg);
            }
        }
    }

    /** Resource pack findings that are only flagged (not kept in threads.yml). Once per player and session. */
    public void notifyModerators(Player player, String key, String text) {
        if (!alertedThisSession.computeIfAbsent(player.getUniqueId(), k -> new HashSet<>()).add(key)) {
            return;
        }
        plugin.getLogger().warning(text);
        modSyncLogger.log(text);
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.hasPermission(CALLOUT_PERMISSION)) {
                Msg.to(p, prefix().append(Msg.text(text, ChatColor.YELLOW)));
            }
        }
    }

    public void forget(UUID uuid) {
        seenThisSession.remove(uuid);
        alertedThisSession.remove(uuid);
    }

    /** Snapshot of each online player's reported names resolved to BLOCK or not. */
    public Map<UUID, Boolean> blockedSnapshot() {
        Map<UUID, Boolean> out = new HashMap<>();
        seenThisSession.forEach((uuid, names) -> out.put(uuid, names.stream().anyMatch(n -> actionFor(n) == Action.BLOCK)));
        return out;
    }

    /**
     * After rules changed: kicks online players whose code is now blocked but wasn't before.
     * @return names of the players that were kicked
     */
    public List<String> kickNewlyBlocked(Map<UUID, Boolean> before, BiConsumer<Player, String> kickForCheat) {
        List<String> kicked = new ArrayList<>();
        for (Map.Entry<UUID, Set<String>> e : seenThisSession.entrySet()) {
            if (Boolean.TRUE.equals(before.get(e.getKey()))) {
                continue;
            }
            String blockedName = e.getValue().stream().filter(n -> actionFor(n) == Action.BLOCK).findFirst().orElse(null);
            Player player = Bukkit.getPlayer(e.getKey());
            if (blockedName != null && player != null && player.isOnline()) {
                kickForCheat.accept(player, "'" + blockedName + "' was set to block in threads.yml");
                kicked.add(player.getName());
            }
        }
        return kicked;
    }

    // ================================================================ review (chat buttons)

    public List<Entry> entries() {
        return List.copyOf(entries);
    }

    public Entry byId(String id) {
        return entries.stream().filter(e -> e.id().equals(id)).findFirst().orElse(null);
    }

    public boolean isFileBroken() {
        return fileBroken;
    }

    public String lastError() {
        return lastError;
    }

    /** Changes an entry's action from the review buttons and writes it to the file. */
    public void setAction(Entry entry, Action action) {
        entry.action = action;
        entry.dirty.add("action");
        scheduleSave();
    }

    public long unreviewedCount() {
        return entries.stream().filter(e -> e.action == Action.FLAGGED && !e.isWildcard()).count();
    }

    /** Reminder for moderators when they join. */
    public void notifyOnJoin(Player moderator) {
        if (fileBroken && moderator.hasPermission("modsync.command.reload")) {
            Msg.to(moderator, prefix().append(Msg.text(lastError, ChatColor.RED)));
            Msg.to(moderator, Msg.text("Fix it, then run /modsync reload. Until then the last working "
                    + "rules are used.", ChatColor.GRAY));
        }
        long count = unreviewedCount();
        if (count > 0 && moderator.hasPermission(REVIEW_PERMISSION)) {
            Msg.to(moderator, prefix()
                    .append(Msg.text(count + " suspicious code entr" + (count == 1 ? "y is" : "ies are")
                            + " waiting for review. ", ChatColor.YELLOW))
                    .append(button("[Click to review]", ChatColor.AQUA, "/modsync review",
                            Msg.text("Show them with Block / Ignore buttons"))));
        }
    }

    static Msg prefix() {
        return Msg.text("[ModSync] ", ChatColor.RED);
    }

    static Msg button(String label, ChatColor color, String command, Msg hover) {
        return Msg.text(label, color)
                .click(command)
                .hover(hover);
    }

    // ================================================================ writing

    private void scheduleSave() {
        if (saveScheduled || !plugin.isEnabled()) {
            return;
        }
        saveScheduled = true;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            saveScheduled = false;
            save();
        }, 40L);
    }

    /** Writes pending entries and changed values. Does nothing while the file has an error. */
    public void save() {
        if (pending.isEmpty() && entries.stream().allMatch(e -> e.dirty.isEmpty())) {
            return;
        }
        String text;
        try {
            text = file.exists() ? Files.readString(file.toPath(), StandardCharsets.UTF_8) : header();
        } catch (IOException e) {
            plugin.getLogger().warning("Could not read threads.yml: " + e.getMessage());
            return;
        }

        // Never touch a file the admin is in the middle of fixing
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(text);
        } catch (InvalidConfigurationException e) {
            fileBroken = true;
            lastError = describeSyntaxError(e, text);
            if (!warnedBrokenOnSave) {
                warnedBrokenOnSave = true;
                plugin.getLogger().warning(lastError);
                plugin.getLogger().warning("New threads.yml entries are kept in memory until the file is fixed "
                        + "and /modsync reload is run.");
            }
            return;
        }

        String newline = text.contains("\r\n") ? "\r\n" : "\n";
        List<String> lines = new ArrayList<>(List.of(text.replace("\r\n", "\n").split("\n", -1)));
        List<?> raw = yaml.getList("threads");
        List<Integer> starts = itemStartLines(lines.toArray(new String[0]));

        if (raw != null && raw.size() == starts.size()) {
            // Map each list item in the file to our entry by name, then patch only changed keys
            for (int i = raw.size() - 1; i >= 0; i--) {
                if (!(raw.get(i) instanceof Map<?, ?> map) || map.get("name") == null) {
                    continue;
                }
                Entry entry = exact(map.get("name").toString());
                if (entry == null || entry.dirty.isEmpty() || pending.contains(entry)) {
                    continue;
                }
                int start = starts.get(i);
                int end = i + 1 < starts.size() ? starts.get(i + 1) : itemBlockEnd(lines, start);
                patch(lines, start, end, entry);
                entry.dirty.clear();
            }
        } else if (entries.stream().anyMatch(e -> e.dirty.contains("action"))) {
            // File layout we can't patch safely: write it fresh so a review decision is not lost
            lines = new ArrayList<>(List.of(render(entries).split("\n", -1)));
            pending.clear();
            entries.forEach(e -> e.dirty.clear());
        }

        if (!pending.isEmpty()) {
            if (raw == null || raw.isEmpty()) {
                // "threads:" with no items (maybe "threads: []"): make sure items can follow
                int idx = -1;
                for (int i = 0; i < lines.size(); i++) {
                    if (lines.get(i).matches("^threads:.*")) {
                        idx = i;
                    }
                }
                if (idx >= 0) {
                    lines.set(idx, "threads:");
                } else {
                    lines.add("threads:");
                }
            }
            while (!lines.isEmpty() && lines.get(lines.size() - 1).isBlank()) {
                lines.remove(lines.size() - 1);
            }
            for (Entry e : pending) {
                lines.add("");
                lines.addAll(List.of(renderEntry(e).split("\n")));
                e.dirty.clear();
            }
            lines.add("");
            pending.clear();
        }

        try {
            File tmp = new File(file.getParentFile(), "threads.yml.tmp");
            Files.writeString(tmp.toPath(), String.join(newline, lines), StandardCharsets.UTF_8);
            Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not write threads.yml: " + e.getMessage());
        }
    }

    private Entry exact(String name) {
        return entries.stream().filter(e -> e.name.equals(name)).findFirst().orElse(null);
    }

    /** Line indexes where a "- " item of the top-level threads: list starts. */
    private static List<Integer> itemStartLines(String[] lines) {
        List<Integer> out = new ArrayList<>();
        int threadsLine = -1;
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].startsWith("threads:")) {
                threadsLine = i;
                break;
            }
        }
        if (threadsLine < 0) {
            return out;
        }
        int indent = -1;
        for (int i = threadsLine + 1; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            int lead = line.length() - line.stripLeading().length();
            if (lead == 0 && !trimmed.startsWith("-")) {
                break; // next top-level key
            }
            if (trimmed.startsWith("- ") || trimmed.equals("-")) {
                if (indent < 0) {
                    indent = lead;
                }
                if (lead == indent) {
                    out.add(i);
                }
            }
        }
        return out;
    }

    private static int itemBlockEnd(List<String> lines, int start) {
        int end = start + 1;
        while (end < lines.size()) {
            String line = lines.get(end);
            if (!line.isBlank() && !line.startsWith(" ") && !line.startsWith("\t") && !line.trim().startsWith("#")) {
                break;
            }
            end++;
        }
        return end;
    }

    /** Replaces "key: value" lines of one entry (keeping indentation and trailing comments). */
    private static void patch(List<String> lines, int start, int end, Entry entry) {
        String itemLine = lines.get(start);
        int itemIndent = itemLine.length() - itemLine.stripLeading().length();
        String childIndent = " ".repeat(itemIndent + 2);
        for (String key : entry.dirty) {
            String value = valueFor(entry, key);
            Pattern p = Pattern.compile("^(\\s*(?:-\\s+)?)" + Pattern.quote(key) + ":(.*)$");
            boolean done = false;
            for (int i = start; i < end; i++) {
                Matcher m = p.matcher(lines.get(i));
                if (m.matches()) {
                    String rest = m.group(2);
                    int comment = rest.indexOf(" #");
                    String trailing = comment >= 0 && !rest.trim().startsWith("\"") ? rest.substring(comment) : "";
                    lines.set(i, m.group(1) + key + ": " + value + trailing);
                    done = true;
                    break;
                }
            }
            if (!done) {
                lines.add(start + 1, childIndent + key + ": " + value);
                end++;
            }
        }
    }

    private static String valueFor(Entry e, String key) {
        return switch (key) {
            case "action" -> e.action.yaml();
            case "players" -> "[" + String.join(", ", e.players) + "]";
            case "last-seen" -> quote(e.lastSeen);
            case "first-seen" -> quote(e.firstSeen);
            case "times-seen" -> String.valueOf(e.timesSeen);
            default -> "";
        };
    }

    private static String renderEntry(Entry e) {
        StringBuilder sb = new StringBuilder();
        sb.append("  - name: ").append(quote(e.name)).append('\n');
        sb.append("    action: ").append(e.action.yaml()).append('\n');
        sb.append("    type: ").append(e.type == null ? "UNKNOWN" : e.type).append('\n');
        sb.append("    players: [").append(String.join(", ", e.players)).append("]\n");
        if (e.firstSeen != null) {
            sb.append("    first-seen: ").append(quote(e.firstSeen)).append('\n');
        }
        if (e.lastSeen != null) {
            sb.append("    last-seen: ").append(quote(e.lastSeen)).append('\n');
        }
        sb.append("    times-seen: ").append(e.timesSeen);
        return sb.toString();
    }

    private static String render(List<Entry> list) {
        StringBuilder sb = new StringBuilder(header());
        if (list.isEmpty()) {
            sb.append("threads: []\n");
            return sb.toString();
        }
        sb.append("threads:\n");
        for (Entry e : list) {
            sb.append('\n').append(renderEntry(e)).append('\n');
        }
        return sb.toString();
    }

    private static String header() {
        return """
                # ModSync thread list
                #
                # Code a player's game loaded that ModSync did not expect is added here as "flagged",
                # and moderators get a chat message with Block / Ignore buttons.
                # You can also change "action" here and run /modsync reload:
                #   flagged = log it and tell moderators (new entries start like this)
                #   block   = kick anyone who has it (players online right now are kicked on reload)
                #   ignore  = allowed, never reported again
                #
                # A name ending in * covers everything that starts with it, e.g. "com.example.launcher.*"
                # Special names: "jvm-attach-listener", "jvm-debugger", "javaagent/<jar name>",
                #                "agent-mod/<mod id>"
                #
                # type: UNKNOWN = code from a jar ModSync didn't expect (often a launcher or a library)
                #       AGENT   = a -javaagent on the game's launch command (some launchers add one)
                # players, first-seen, last-seen and times-seen are filled in by ModSync.

                """;
    }

    // ================================================================ first start / migration

    /**
     * Creates threads.yml. Moves the old config.yml lists (whitelisted-threads -> ignore,
     * blacklisted-threads -> block; they matched prefixes, so a * is added) and the entries of
     * suspicious-threads.txt (-> flagged).
     */
    private void createWithMigration() {
        plugin.getDataFolder().mkdirs();
        Map<String, Entry> migrated = new LinkedHashMap<>();
        FileConfiguration config = plugin.getConfig();
        for (String name : config.getStringList("whitelisted-threads")) {
            addMigrated(migrated, name, Action.IGNORE);
        }
        for (String name : config.getStringList("blacklisted-threads")) {
            addMigrated(migrated, name, Action.BLOCK);
        }

        File oldLog = new File(plugin.getDataFolder(), "suspicious-threads.txt");
        if (oldLog.exists()) {
            Pattern line = Pattern.compile("^\\[([^\\]]+)\\] Player (\\S+) .*thread: (.+)$");
            try {
                for (String l : Files.readAllLines(oldLog.toPath(), StandardCharsets.UTF_8)) {
                    Matcher m = line.matcher(l.trim());
                    if (!m.matches()) {
                        continue;
                    }
                    String name = stableName(m.group(3).trim());
                    if (m.group(3).contains("/0x")) {
                        continue; // JVM-generated classes reported by older versions (false positives)
                    }
                    boolean covered = migrated.values().stream().anyMatch(r -> r.isWildcard() && r.matches(name));
                    if (covered) {
                        continue; // already an ignore / block rule from config.yml
                    }
                    Entry e = migrated.get(name);
                    if (e == null) {
                        e = new Entry(name);
                        e.action = Action.FLAGGED;
                        e.type = l.contains("(AGENT)") ? "AGENT" : "UNKNOWN";
                        String when = m.group(1).replace('T', ' ');
                        e.firstSeen = when.length() >= 16 ? when.substring(0, 16) : when;
                        migrated.put(name, e);
                    }
                    e.lastSeen = e.firstSeen;
                    e.timesSeen++;
                    if (e.players.size() < MAX_PLAYERS_LISTED) {
                        e.players.add(m.group(2));
                    }
                }
                Files.move(oldLog.toPath(), new File(plugin.getDataFolder(), "suspicious-threads-old.txt").toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                plugin.getLogger().warning("Could not read suspicious-threads.txt: " + e.getMessage());
            }
        }

        try {
            Files.writeString(file.toPath(), render(new ArrayList<>(migrated.values())), StandardCharsets.UTF_8);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not create threads.yml: " + e.getMessage());
            return;
        }
        if (!migrated.isEmpty()) {
            plugin.getLogger().info("Created threads.yml with " + migrated.size()
                    + " entries from config.yml (whitelisted-threads / blacklisted-threads) and suspicious-threads.txt."
                    + " Those config.yml keys are no longer used and can be deleted.");
        }
    }

    private static void addMigrated(Map<String, Entry> out, String name, Action action) {
        if (name == null || name.isBlank()) {
            return;
        }
        String n = name.trim().endsWith("*") ? name.trim() : name.trim() + "*";
        Entry e = new Entry(n);
        e.action = action;
        e.type = "RULE";
        out.putIfAbsent(n, e);
    }

    // ================================================================ helpers

    private static String now() {
        return LocalDateTime.now().format(TIME);
    }

    private static String str(Object o, String fallback) {
        return o == null ? fallback : o.toString();
    }

    private static String quote(String s) {
        if (s == null) {
            return "\"\"";
        }
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    /**
     * Hidden classes are named like "com.example.Foo/0x00007f308000"; the address changes on every
     * launch, so rules use the name without it.
     */
    public static String stableName(String name) {
        return name.replaceAll("/0x[0-9a-fA-F]+$", "");
    }

    static String id(String name) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(name.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d, 0, 4);
        } catch (Exception e) {
            return Integer.toHexString(name.hashCode());
        }
    }

    /** For console senders, who can't click. */
    static boolean canClick(CommandSender sender) {
        return sender instanceof Player;
    }
}
