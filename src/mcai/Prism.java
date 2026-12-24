package mcai;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** Finds Prism Launcher, reads its accounts and instances, and asks it to launch games. Never edits either. */
final class Prism {
    private static final String FLATPAK_ID = "org.prismlauncher.PrismLauncher";

    record Account(String name, boolean offline, boolean active) {}

    record Instance(String id, String name, Path folder, String minecraft, long lastPlayed) {}

    final Path data;
    final List<String> command;
    final boolean flatpak;

    Prism(Path data, List<String> command, boolean flatpak) {
        this.data = data;
        this.command = List.copyOf(command);
        this.flatpak = flatpak;
    }

    static Prism find() {
        String dataOverride = Os.env("MINECRAFT_AI_PRISM_DATA");
        String commandOverride = Os.env("MINECRAFT_AI_PRISM");
        List<Prism> found = new ArrayList<>();
        if (dataOverride != null && commandOverride != null) {
            found.add(new Prism(Path.of(dataOverride), List.of(commandOverride), false));
        } else {
            found.addAll(running());
            found.addAll(installed());
        }
        for (Prism prism : found) {
            if (Files.isRegularFile(prism.data.resolve("accounts.json"))) return prism;
        }
        if (found.isEmpty()) {
            throw new Problem("Prism Launcher was not found. Install it, open it once and sign in, then run this again.\n"
                + "If it is in an unusual place, set MINECRAFT_AI_PRISM (the program) and MINECRAFT_AI_PRISM_DATA (its data folder).");
        }
        throw new Problem("Prism Launcher has no accounts yet (looked in " + found.getFirst().data + ").\n"
            + "Open it, add your account and one more for the bot (Accounts > Manage Accounts > Add Offline), then run this again.");
    }

    /** The copy that is open right now comes first: that is the one the user means. */
    private static List<Prism> running() {
        List<Prism> found = new ArrayList<>();
        ProcessHandle.allProcesses().forEach(process -> {
            String program = process.info().command().orElse("");
            String file = program.replace('\\', '/');
            file = file.substring(file.lastIndexOf('/') + 1).toLowerCase();
            if (!file.equals("prismlauncher") && !file.equals("prismlauncher.exe")) return;
            Path exe = Path.of(program);
            if (Os.WINDOWS) {
                found.add(new Prism(dataFor(exe, windowsData()), List.of(program), false));
                return;
            }
            String environment = read(Path.of("/proc/" + process.pid() + "/environ"));
            if (exe.startsWith("/app")) { // the path inside a Flatpak
                found.add(flatpakCopy());
                return;
            }
            String appImage = variable(environment, "APPIMAGE");
            String start = appImage != null ? appImage : program;
            Path folder = argumentAfter(process.pid(), "-d", "--dir");
            if (folder != null) found.add(new Prism(folder, List.of(start, "-d", folder.toString()), false));
            else found.add(new Prism(dataFor(Path.of(start), linuxData()), List.of(start), false));
        });
        return found;
    }

    private static List<Prism> installed() {
        List<Prism> found = new ArrayList<>();
        if (Os.WINDOWS) {
            List<Path> folders = new ArrayList<>();
            for (String base : new String[] {"LOCALAPPDATA", "ProgramFiles", "ProgramFiles(x86)"}) {
                String root = Os.env(base);
                if (root == null) continue;
                folders.add(Path.of(root, "Programs", "PrismLauncher"));
                folders.add(Path.of(root, "PrismLauncher"));
            }
            Path exe = Os.findProgram("prismlauncher", folders);
            if (exe != null) found.add(new Prism(dataFor(exe, windowsData()), List.of(exe.toString()), false));
            return found;
        }
        Path exe = Os.findProgram("prismlauncher", List.of(Path.of("/usr/bin"), Path.of("/usr/local/bin")));
        if (exe != null) found.add(new Prism(dataFor(exe, linuxData()), List.of(exe.toString()), false));
        if (Files.isDirectory(flatpakData()) && Os.findProgram("flatpak", List.of()) != null) found.add(flatpakCopy());
        return found;
    }

    private static Prism flatpakCopy() {
        return new Prism(flatpakData(), List.of("flatpak", "run", FLATPAK_ID), true);
    }

    private static Path linuxData() {
        String share = Os.env("XDG_DATA_HOME");
        return (share != null ? Path.of(share) : Os.USER_HOME.resolve(".local/share")).resolve("PrismLauncher");
    }

    private static Path flatpakData() {
        return Os.USER_HOME.resolve(".var/app/" + FLATPAK_ID + "/data/PrismLauncher");
    }

    private static Path windowsData() {
        String roaming = Os.env("APPDATA");
        return (roaming != null ? Path.of(roaming) : Os.USER_HOME.resolve("AppData/Roaming")).resolve("PrismLauncher");
    }

    /** Portable copies keep their data next to the program. */
    private static Path dataFor(Path exe, Path normal) {
        for (Path folder = exe.getParent(); folder != null; folder = folder.getParent()) {
            if (Files.isRegularFile(folder.resolve("portable.txt"))) {
                Path nested = folder.resolve("UserData");
                return Files.isDirectory(nested) ? nested : folder;
            }
            if (!folder.endsWith("bin")) break;
        }
        return normal;
    }

    private static Path argumentAfter(long pid, String... names) {
        String[] arguments = read(Path.of("/proc/" + pid + "/cmdline")).split("\0");
        for (int i = 0; i + 1 < arguments.length; i++) {
            if (!List.of(names).contains(arguments[i])) continue;
            Path folder = Path.of(arguments[i + 1]);
            if (folder.isAbsolute()) return folder;
        }
        return null;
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
        List<Account> accounts = new ArrayList<>();
        try {
            Map<String, Object> root = Json.parseObject(Files.readString(file));
            for (Object item : Json.list(root.get("accounts"))) {
                Map<String, Object> account = Json.object(item);
                String name = Json.string(Json.object(account.get("profile")).get("name"), "");
                if (name.isEmpty()) continue;
                accounts.add(new Account(name, "Offline".equalsIgnoreCase(Json.string(account.get("type"), "")),
                    Boolean.TRUE.equals(account.get("active"))));
            }
        } catch (IOException | IllegalArgumentException e) {
            throw new Problem("Could not read Prism's accounts (" + file + "): " + e.getMessage());
        }
        return accounts;
    }

    /** The account with exactly this name, or null. */
    static Account account(List<Account> accounts, String name) {
        return accounts.stream().filter(a -> a.name.equals(name)).findFirst().orElse(null);
    }

    Path instancesFolder() {
        Path fallback = data.resolve("instances");
        Path settings = data.resolve("prismlauncher.cfg");
        if (!Files.isRegularFile(settings)) return fallback;
        for (String line : read(settings).split("\\R")) {
            if (!line.startsWith("InstanceDir=")) continue;
            String value = unescape(line.substring("InstanceDir=".length()));
            if (value.isBlank()) return fallback;
            try {
                return data.resolve(value).normalize();
            } catch (InvalidPathException e) {
                return fallback;
            }
        }
        return fallback;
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
        for (String line : read(folder.resolve("instance.cfg")).split("\\R")) {
            if (line.startsWith(key + "=")) return unescape(line.substring(key.length() + 1));
        }
        return "";
    }

    List<Instance> instances() {
        List<Instance> found = new ArrayList<>();
        Path root = instancesFolder();
        if (!Files.isDirectory(root)) return found;
        try (Stream<Path> folders = Files.list(root)) {
            for (Path folder : folders.sorted().toList()) {
                if (!Files.isRegularFile(folder.resolve("instance.cfg"))) continue;
                String minecraft = "";
                try {
                    Map<String, Object> pack = Json.parseObject(Files.readString(folder.resolve("mmc-pack.json")));
                    for (Object item : Json.list(pack.get("components"))) {
                        Map<String, Object> component = Json.object(item);
                        if ("net.minecraft".equals(component.get("uid"))) minecraft = Json.string(component.get("version"), "");
                    }
                } catch (IOException | IllegalArgumentException e) {
                    continue; // not an instance we could use
                }
                long played = 0;
                try {
                    played = Long.parseLong(setting(folder, "lastLaunchTime"));
                } catch (NumberFormatException ignored) {
                    // never launched
                }
                String id = folder.getFileName().toString();
                String name = setting(folder, "name");
                found.add(new Instance(id, name.isEmpty() ? id : name, folder, minecraft, played));
            }
        } catch (IOException e) {
            throw new Problem("Could not read Prism's instances in " + root + ": " + e.getMessage());
        }
        return found;
    }

    /** The most recently played instance with the right Minecraft version, or null. */
    static Instance bestPlayerInstance(List<Instance> instances, String remembered, String version) {
        List<Instance> usable = instances.stream()
            .filter(i -> i.minecraft.equals(version) && !Files.exists(i.folder.resolve(BotInstance.MARKER))).toList();
        return usable.stream().filter(i -> i.id.equals(remembered)).findFirst()
            .or(() -> usable.stream().max(Comparator.comparingLong(Instance::lastPlayed))).orElse(null);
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
            line = line.toLowerCase();
            wanted = wanted.toLowerCase();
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
