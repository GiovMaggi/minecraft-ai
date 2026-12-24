package mcai;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.List;
import java.util.Map;

/** Finds Prism Launcher, reads its accounts and instances, and asks it to launch games. Never edits either. */
final class Prism {
    private static final String FLATPAK_ID = "org.prismlauncher.PrismLauncher";

    record Account(String name, boolean offline, boolean active) {}
    record PlayerInstance(String id, String name, Path folder, String launchId) {
        String selectionKey(Path primary) {
            return primary.equals(folder.getParent()) ? id : folder.toString();
        }
    }

    private static final Pattern WINDOWS_ARGUMENT = Pattern.compile("(?:[^\\s\"]|\"[^\"]*\")+");

    final Path data;
    final List<String> command;
    final boolean flatpak;

    Prism(Path data, List<String> command, boolean flatpak) {
        this.data = data;
        this.command = List.copyOf(command);
        this.flatpak = flatpak;
    }

    static Prism find() {
        Path dataOverride = Os.environmentPath("MINECRAFT_AI_PRISM_DATA");
        Path commandOverride = Os.environmentPath("MINECRAFT_AI_PRISM");
        if (Os.env("MINECRAFT_AI_PRISM_DATA") != null && dataOverride == null) {
            throw new Problem("MINECRAFT_AI_PRISM_DATA must be a valid folder path.");
        }
        List<Prism> found;
        if (Os.env("MINECRAFT_AI_PRISM") != null) {
            if (commandOverride == null) throw new Problem("MINECRAFT_AI_PRISM must name a Prism Launcher executable.");
            if (!commandOverride.isAbsolute() && commandOverride.getParent() == null && !Os.isExecutable(commandOverride)) {
                String name = commandOverride.toString();
                if (Os.WINDOWS) name = name.replaceFirst("(?i)\\.(exe|cmd|bat)$", "");
                commandOverride = Os.findProgram(name, List.of());
            }
            if (commandOverride == null || !Os.isExecutable(commandOverride)) {
                throw new Problem("MINECRAFT_AI_PRISM does not point to an executable Prism Launcher.");
            }
            Path exe = commandOverride.toAbsolutePath().normalize();
            Path data = dataOverride != null ? dataOverride : configuredData(exe);
            found = List.of(nativeCopy(exe, data));
        } else {
            found = new ArrayList<>(running());
            if (dataOverride == null && !found.isEmpty()) return withAccounts(found);
            found.addAll(installed());
            if (dataOverride != null) {
                Path data = dataOverride.toAbsolutePath().normalize();
                Prism matching = found.stream().filter(p -> p.data.equals(data)).findFirst().orElse(null);
                if (matching != null) return withAccounts(List.of(matching));
                if (!found.isEmpty()) {
                    Prism first = found.getFirst();
                    if (first.flatpak) {
                        found = List.of(new Prism(data, List.of("flatpak", "run", FLATPAK_ID, "--dir", data.toString()), true));
                    } else {
                        found = List.of(nativeCopy(Path.of(first.command.getFirst()), data));
                    }
                }
            }
        }
        return withAccounts(found);
    }

    private static Prism withAccounts(List<Prism> found) {
        for (Prism prism : found) {
            if (Files.isRegularFile(prism.data.resolve("accounts.json"))) return prism;
        }
        if (found.isEmpty()) {
            throw new Problem("Prism Launcher was not found. Install it, open it once and sign in, then run this again.\n"
                + "If it is in an unusual place, set MINECRAFT_AI_PRISM (the program) and MINECRAFT_AI_PRISM_DATA (its data folder).");
        }
        throw new Problem("Prism Launcher has no accounts file (looked in " + found.getFirst().data + ").\n"
            + "Open it, add your account and one more for the bot (Accounts > Manage Accounts > Add Offline), then run this again.");
    }

    private static Prism nativeCopy(Path executable, Path data) {
        Path folder = data.toAbsolutePath().normalize();
        return new Prism(folder, List.of(executable.toString(), "--dir", folder.toString()), false);
    }

    /** Prefer the launcher that is open, including its data directory. */
    private static List<Prism> running() {
        List<Prism> found = new ArrayList<>();
        if (Os.WINDOWS) {
            String json = Os.output(10, "powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
                "[Console]::OutputEncoding=[Text.Encoding]::UTF8; "
                    + "ConvertTo-Json -Compress @(Get-CimInstance Win32_Process -Filter \\\"Name='prismlauncher.exe'\\\""
                    + " | Select-Object ExecutablePath,CommandLine)");
            if (json == null || json.isBlank()) return found;
            for (Object item : Json.list(Json.parse(json.strip()))) {
                Map<String, Object> process = Json.object(item);
                Path exe = path(Json.string(process.get("ExecutablePath"), ""));
                if (exe == null) continue;
                Path dir = windowsDataArgument(Json.string(process.get("CommandLine"), ""));
                found.add(nativeCopy(exe, dir != null && dir.isAbsolute() ? dir : configuredData(exe)));
            }
            return found;
        }
        try (var processes = ProcessHandle.allProcesses()) {
            processes.forEach(process -> {
                Path exe = path(process.info().command().orElse(""));
                if (exe == null || !exe.getFileName().toString().equals("prismlauncher")) return;
                Path proc = Path.of("/proc", Long.toString(process.pid()));
                String environment = read(proc.resolve("environ"));
                if (exe.startsWith("/app") && FLATPAK_ID.equals(variable(environment, "FLATPAK_ID"))) {
                    found.add(flatpakCopy());
                    return;
                }
                Path image = path(variable(environment, "APPIMAGE"));
                Path start = image != null ? image : exe;
                Path folder = null;
                try {
                    // Prism changes its working directory to the active data directory.
                    Path cwd = Files.readSymbolicLink(proc.resolve("cwd"));
                    if (Files.isRegularFile(cwd.resolve("prismlauncher.cfg")) || Files.isRegularFile(cwd.resolve("accounts.json"))) folder = cwd;
                } catch (IOException ignored) {
                    // The launcher could have quit while scanning.
                }
                if (folder == null) {
                    folder = dataArgument(List.of(read(proc.resolve("cmdline")).split("\0")));
                    if (folder == null) folder = path(variable(environment, "PRISMLAUNCHER_DATA_DIR"));
                    if (folder == null || !folder.isAbsolute()) folder = configuredData(exe);
                }
                if (Os.isExecutable(start)) found.add(nativeCopy(start, folder));
            });
        }
        return found;
    }

    static Path windowsDataArgument(String commandLine) {
        List<String> arguments = WINDOWS_ARGUMENT.matcher(commandLine).results().map(match -> match.group().replace("\"", "")).toList();
        return dataArgument(arguments);
    }

    private static Path dataArgument(List<String> arguments) {
        Path result = null;
        for (int i = 1; i < arguments.size(); i++) {
            String arg = arguments.get(i);
            if (arg.equals("--")) break;
            if ((arg.equals("-d") || arg.equals("--dir")) && i + 1 < arguments.size()) result = path(arguments.get(++i));
            else if (arg.startsWith("--dir=") || arg.startsWith("-d=")) result = path(arg.substring(arg.indexOf('=') + 1));
        }
        return result;
    }

    private static List<Prism> installed() {
        List<Path> folders = new ArrayList<>();
        if (Os.WINDOWS) {
            Os.addFolder(folders, "LOCALAPPDATA", "Programs/PrismLauncher");
            Os.addFolder(folders, "LOCALAPPDATA", "PrismLauncher");
            Os.addFolder(folders, "LOCALAPPDATA", "Microsoft/WinGet/Links");
            Os.addFolder(folders, "ProgramFiles", "PrismLauncher");
            Os.addFolder(folders, "ProgramFiles(x86)", "PrismLauncher");
            Os.addFolder(folders, "SCOOP", "shims");
            folders.add(Os.USER_HOME.resolve("scoop/shims"));
        } else {
            folders.add(Os.USER_HOME.resolve(".local/bin"));
            Os.addFolder(folders, "XDG_BIN_HOME", "");
            folders.addAll(List.of(Path.of("/usr/bin"), Path.of("/usr/local/bin")));
        }
        List<Prism> found = new ArrayList<>();
        for (Path exe : Os.findPrograms("prismlauncher", folders)) found.add(nativeCopy(exe, configuredData(exe)));
        if (!Os.WINDOWS && Files.isDirectory(flatpakData()) && Os.findProgram("flatpak", List.of()) != null) {
            found.add(flatpakCopy());
        }
        return found;
    }

    private static Prism flatpakCopy() {
        return new Prism(flatpakData(), List.of("flatpak", "run", FLATPAK_ID), true);
    }

    private static Path flatpakData() {
        return Os.USER_HOME.resolve(".var/app/" + FLATPAK_ID + "/data/PrismLauncher");
    }

    private static Path configuredData(Path exe) {
        Path override = Os.environmentPath("PRISMLAUNCHER_DATA_DIR");
        if (override != null) return override;
        Path base = Os.environmentPath(Os.WINDOWS ? "APPDATA" : "XDG_DATA_HOME");
        if (base == null) base = Os.USER_HOME.resolve(Os.WINDOWS ? "AppData/Roaming" : ".local/share");
        Path fallback = base.resolve("PrismLauncher");
        Path root = exe.getParent();
        if (root == null) return fallback;
        // Linux portable distributions keep their executable in bin. Windows keeps it at the root.
        if (!Os.WINDOWS && root.endsWith("bin") && root.getParent() != null) root = root.getParent();
        return portableData(root, fallback);
    }

    static Path portableData(Path root, Path fallback) {
        Path nested = root.resolve("UserData");
        if (Files.isDirectory(nested)) return nested;
        return Files.isRegularFile(root.resolve("portable.txt")) ? root : fallback;
    }

    private static Path path(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Path.of(value);
        } catch (InvalidPathException e) {
            return null;
        }
    }

    private static String variable(String environment, String name) {
        for (String entry : environment.split("\0")) {
            if (entry.startsWith(name + "=")) return entry.substring(name.length() + 1);
        }
        return null;
    }

    private static String read(Path file) {
        try {
            return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    List<Account> accounts() {
        Path file = data.resolve("accounts.json");
        Map<String, Account> accounts = new LinkedHashMap<>();
        try {
            Map<String, Object> root = Json.parseObject(Files.readString(file));
            if (!(root.get("accounts") instanceof List<?> entries)) throw new IllegalArgumentException("missing accounts list");
            for (Object item : entries) {
                Map<String, Object> account = Json.object(item);
                String name = Json.string(Json.object(account.get("profile")).get("name"), "");
                String type = Json.string(account.get("type"), "");
                boolean offline = type.equals("Offline");
                if (!name.isBlank() && (offline || type.equals("MSA"))) {
                    // Prism launches the first account with an exact matching profile name.
                    accounts.putIfAbsent(name, new Account(name, offline, Boolean.TRUE.equals(account.get("active"))));
                }
            }
        } catch (IOException | IllegalArgumentException e) {
            throw new Problem("Could not read Prism's accounts (" + file + "): " + e.getMessage());
        }
        return List.copyOf(accounts.values());
    }

    /** The account with exactly this name, or null. */
    static Account account(List<Account> accounts, String name) {
        return accounts.stream().filter(a -> a.name.equals(name)).findFirst().orElse(null);
    }

    Path instancesFolder() {
        Path primary = path(settingInFile(data.resolve("prismlauncher.cfg"), "InstanceDir"));
        return primary == null ? data.resolve("instances") : data.resolve(primary).normalize();
    }

    private List<Path> instanceRoots(Path primary) {
        var roots = new LinkedHashSet<Path>();
        roots.add(primary);
        String additional = settingInFile(data.resolve("prismlauncher.cfg"), "AdditionalInstanceDirs");
        if (!additional.isBlank()) {
            try {
                for (Object entry : Json.list(Json.parse(additional))) {
                    Path folder = path(Json.string(entry, ""));
                    if (folder != null) roots.add(data.resolve(folder).normalize());
                }
            } catch (IllegalArgumentException ignored) {
                // A malformed additional directory list leaves the primary folder available.
            }
        }
        return List.copyOf(roots);
    }

    /** Undoes the quoting Prism uses in its settings files. */
    static String unescape(String value) {
        String text = value.strip();
        if (text.length() >= 2 && text.startsWith("\"") && text.endsWith("\"")) text = text.substring(1, text.length() - 1);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c != '\\' || i + 1 == text.length()) {
                out.append(c);
                continue;
            }
            char escape = text.charAt(++i);
            if (escape == 'x') {
                int end = i + 1;
                while (end < text.length() && end < i + 5 && Character.digit(text.charAt(end), 16) >= 0) end++;
                if (end > i + 1) {
                    out.append((char) Integer.parseInt(text.substring(i + 1, end), 16));
                    i = end - 1;
                    continue;
                }
            }
            out.append(escape);
        }
        return out.toString();
    }

    static String setting(Path folder, String key) {
        return settingInFile(folder.resolve("instance.cfg"), key);
    }

    private static String settingInFile(Path file, String key) {
        for (String line : read(file).split("\\R")) {
            if (line.startsWith(key + "=")) return unescape(line.substring(key.length() + 1));
        }
        return "";
    }

    /** Lists personal instances of the version served by the bot. */
    List<PlayerInstance> compatibleInstances(Path primary) throws IOException {
        List<PlayerInstance> found = new ArrayList<>();
        Map<String, Integer> ids = new HashMap<>();
        Map<String, Integer> uuids = new HashMap<>();
        var scanned = new LinkedHashSet<Path>();
        for (Path root : instanceRoots(primary)) {
            if (!Files.isDirectory(root)) continue;
            try (var folders = Files.list(root)) {
                if (!scanned.add(root.toRealPath())) continue;
                for (Path folder : folders.toList()) {
                    if (!Files.isRegularFile(folder.resolve("instance.cfg"))) continue;
                    String id = folder.getFileName().toString();
                    String uuid = setting(folder, "uuid");
                    ids.merge(id, 1, Integer::sum);
                    if (!uuid.isBlank()) uuids.merge(uuid, 1, Integer::sum);
                    if (id.equalsIgnoreCase(BotInstance.ID) || Files.exists(folder.resolve(BotInstance.MARKER))
                            || Files.exists(folder.resolve(BotInstance.PLAYER_MARKER)) || !compatible(folder)) continue;
                    String name = setting(folder, "name");
                    found.add(new PlayerInstance(id, name.isBlank() ? id : name, folder, uuid));
                }
            } catch (IOException e) {
                if (root.equals(primary)) throw e;
            }
        }
        return found.stream().filter(option -> ids.get(option.id) == 1
                || (!option.launchId.isBlank() && uuids.get(option.launchId) == 1 && !ids.containsKey(option.launchId)))
            .map(option -> ids.get(option.id) != 1 ? option : new PlayerInstance(option.id, option.name, option.folder, option.id))
            .sorted(Comparator.comparing(PlayerInstance::name, String.CASE_INSENSITIVE_ORDER).thenComparing(option -> option.folder.toString()))
            .toList();
    }

    private static boolean compatible(Path folder) {
        try {
            Map<String, Object> pack = Json.parseObject(Files.readString(folder.resolve("mmc-pack.json")));
            for (Object entry : Json.list(pack.get("components"))) {
                Map<String, Object> component = Json.object(entry);
                if ("net.minecraft".equals(component.get("uid"))) return BotInstance.MINECRAFT.equals(component.get("version"));
            }
        } catch (IOException | IllegalArgumentException ignored) {
            // An incomplete instance does not have a known Minecraft version.
        }
        return false;
    }

    /** Asks Prism (open or not) to start an instance. */
    void launch(String instance, String account, String server) {
        List<String> full = new ArrayList<>(command);
        full.addAll(List.of("--launch", instance, "--profile", account));
        if (server != null) full.addAll(List.of("--server", server));
        try {
            new ProcessBuilder(full).redirectInput(Os.nullDevice()).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD).directory(Os.USER_HOME.toFile()).start();
        } catch (IOException e) {
            throw new Problem("Could not start Prism Launcher (" + String.join(" ", command) + "): " + e.getMessage());
        }
    }

    /** Running games of one instance. Prism passes the instance folder to every game it starts. */
    List<Long> games(Path instance) {
        String folder = instance.toString().replace('\\', '/');
        List<Long> pids = new ArrayList<>();
        Os.javaProcesses().forEach((pid, line) -> {
            if (belongsTo(line, folder) || (!Os.WINDOWS && worksIn(pid, folder))) pids.add(pid);
        });
        return pids;
    }

    static boolean belongsTo(String commandLine, String folder) {
        String line = commandLine.replace('\\', '/');
        String wanted = folder + "/natives";
        if (File.separatorChar == '\\') {
            line = line.toLowerCase(Locale.ROOT);
            wanted = wanted.toLowerCase(Locale.ROOT);
        }
        return line.contains(wanted);
    }

    private static boolean worksIn(long pid, String folder) {
        try {
            String current = Files.readSymbolicLink(Path.of("/proc/" + pid + "/cwd")).toString();
            return current.equals(folder + "/minecraft") || current.equals(folder + "/.minecraft");
        } catch (IOException e) {
            return false;
        }
    }
}
