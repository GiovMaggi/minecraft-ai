package mcai;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The bot's own Prism instance. Everything in it comes from this project's vendor folder; only
 * Minecraft itself is downloaded, by Prism, from Mojang. The world lives inside this instance.
 */
final class BotInstance {
    static final String ID = "Minecraft-AI";
    static final String PLAYER_ID = "Minecraft-AI-Player";
    static final String PLAYER_MARKER = ".minecraft-ai-player";
    static final String HEADLESS_AGENT = "headlessmc-lwjgl-agent-0.2.0.jar";
    private static final String HEADLESS_ARGS = "-javaagent:ai/" + HEADLESS_AGENT;
    static final String MARKER = ".minecraft-ai";
    static final String MINECRAFT = "26.3";
    private static final List<String> GAME = List.of("org.lwjgl3", "net.minecraft");
    private static final List<String> LOADER = List.of("net.fabricmc.intermediary", "net.fabricmc.fabric-loader");

    final Path source;
    final Path folder;

    BotInstance(Path source, Path instances) {
        this.source = source;
        this.folder = instances.resolve(ID);
    }

    Path game() {
        return folder.resolve("minecraft");
    }

    Path server() {
        return game().resolve("server");
    }

    Path world() {
        return server().resolve("world");
    }

    Path link() {
        return game().resolve("ai").resolve("link.json");
    }

    /** Creates or repairs the instance. Keeps the world, the bot's memory and changed game settings. */
    void install(Path java, boolean ownJavaCopy, int serverPort, int apiPort, String apiKey) {
        Path marker = folder.resolve(MARKER);
        if (Files.exists(folder) && !Files.exists(marker)) {
            throw new Problem("Prism already has an instance folder called " + ID + " that this project did not make:\n"
                + folder + "\nRename or remove it, then run this again.");
        }
        try {
            Files.createDirectories(folder);
            if (!Files.exists(marker)) Files.writeString(marker, "Made by minecraft-ai. The world is in minecraft/server/world.\n");
            Path javaForGame = java;
            Path ai = game().resolve("ai");
            if (ownJavaCopy) { // a sandboxed Prism cannot see files outside its own folder
                Path copy = ai.resolve("java");
                javaForGame = copy.resolve("bin").resolve(java.getFileName().toString());
                if (!Files.isRegularFile(javaForGame)) {
                    Os.deleteTree(copy);
                    Os.copyTree(java.getParent().getParent(), copy);
                }
            }
            Path jar = ai.resolve("minecraft-ai.jar");
            Os.copyIfDifferent(source.resolve("minecraft-ai.jar"), jar);
            Os.copyIfDifferent(source.resolve("vendor/headless").resolve(HEADLESS_AGENT), ai.resolve(HEADLESS_AGENT));

            components(folder, true);
            Path mods = game().resolve("mods");
            mirror(source.resolve("vendor/mods"), mods);
            mirror(source.resolve("vendor/loader"), folder.resolve("libraries"));

            Path settings = folder.resolve("instance.cfg");
            String current = Files.exists(settings) ? Files.readString(settings) : instanceSettings("Minecraft AI", javaForGame);
            String headless = headlessSettings(current);
            if (!headless.equals(current) || !Files.exists(settings)) Os.write(settings, headless);
            Path options = game().resolve("options.txt");
            if (!Files.exists(options)) Os.copyIfDifferent(source.resolve("assets/options.txt"), options);
            Os.copyIfDifferent(source.resolve("assets/baritone.txt"), game().resolve("baritone/settings.txt"));
            Os.copyIfDifferent(source.resolve("assets/profile.json"), game().resolve("config/profiles/default.json"));

            String relay = "\"" + slashes(consoleJava(javaForGame)) + "\" -Xmx32m -cp \"" + slashes(jar) + "\" mcai.Relay \"" + slashes(link()) + "\"";
            Path config = game().resolve("config/mindcraft.json");
            Os.write(config, botConfig(Files.readString(source.resolve("assets/mindcraft.json")), serverPort, apiPort, apiKey, relay));
            Os.ownerOnly(config);
        } catch (IOException e) {
            throw new Problem("Could not set up the bot's instance in " + folder + ": " + e.getMessage());
        }
    }

    /** Reuses an owned player instance or claims a free folder without modifying any other pack. */
    static String installPlayer(Path source, Path instances, String remembered, Path java, boolean sandboxed) throws IOException {
        if (remembered.matches(PLAYER_ID + "(?:-[0-9]+)?") && ownsPlayer(instances.resolve(remembered))) {
            return preparePlayer(source, instances.resolve(remembered), java, sandboxed);
        }
        Files.createDirectories(instances);
        for (int suffix = 1; ; suffix++) {
            String id = suffix == 1 ? PLAYER_ID : PLAYER_ID + "-" + suffix;
            Path folder = instances.resolve(id);
            if (!ownsPlayer(folder)) {
                try {
                    Files.createDirectory(folder);
                } catch (FileAlreadyExistsException e) {
                    continue;
                }
                Files.writeString(folder.resolve(PLAYER_MARKER), "Dedicated Minecraft AI player instance.\n");
            }
            return preparePlayer(source, folder, java, sandboxed);
        }
    }

    private static boolean ownsPlayer(Path folder) {
        return Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)
            && Files.isRegularFile(folder.resolve(PLAYER_MARKER), LinkOption.NOFOLLOW_LINKS);
    }

    private static String preparePlayer(Path source, Path folder, Path java, boolean sandboxed) throws IOException {
        if (!Files.exists(folder.resolve("instance.cfg"))) {
            components(source, folder, false);
            Os.write(folder.resolve("instance.cfg"), instanceSettings("Minecraft AI (you)", sandboxed ? null : java)
                .replaceAll("(?m)^(OverrideWindow|OverrideMemory)=true$", "$1=false"));
        }
        return folder.getFileName().toString();
    }

    /** Updates only the bot's Java settings, retaining any active instance-specific JVM arguments. */
    static String headlessSettings(String config) {
        String activeArgs = "";
        if (config.lines().anyMatch("OverrideJavaArgs=true"::equals)) {
            activeArgs = config.lines().filter(line -> line.startsWith("JvmArgs="))
                .map(line -> line.substring("JvmArgs=".length())).findFirst().orElse("");
        }
        if (activeArgs.contains(HEADLESS_ARGS)) return config;
        String args = activeArgs.startsWith("\"") ? "\"" + HEADLESS_ARGS + " " + activeArgs.substring(1)
            : (HEADLESS_ARGS + " " + activeArgs).stripTrailing();
        return config.replaceAll("(?m)^(?:OverrideJavaArgs|JvmArgs)=.*\\R?", "").stripTrailing()
            + "\nOverrideJavaArgs=true\nJvmArgs=" + args + "\n";
    }

    private void components(Path target, boolean loader) throws IOException {
        components(source, target, loader);
    }

    /** Prism uses version files in "patches" as they are, without asking any server about them. */
    private static void components(Path source, Path target, boolean loader) throws IOException {
        List<Object> components = new java.util.ArrayList<>();
        for (String uid : loader ? Stream.concat(GAME.stream(), LOADER.stream()).toList() : GAME) {
            Path patch = source.resolve("vendor/prism").resolve(uid + ".json");
            Map<String, Object> meta = Json.parseObject(Files.readString(patch));
            Os.copyIfDifferent(patch, target.resolve("patches").resolve(uid + ".json"));
            Map<String, Object> component = Json.of("cachedName", meta.get("name"), "cachedVersion", meta.get("version"),
                "uid", uid, "version", meta.get("version"));
            if (uid.equals("net.minecraft")) component.put("important", true);
            components.add(component);
        }
        Path pack = target.resolve("mmc-pack.json");
        if (!Files.exists(pack)) Os.write(pack, Json.pretty(Json.of("components", components, "formatVersion", 1)));
    }

    /** Makes a folder of jars match ours exactly: an extra or missing mod would change how the bot behaves. */
    private static void mirror(Path from, Path to) throws IOException {
        Files.createDirectories(to);
        Set<String> wanted;
        try (Stream<Path> files = Files.list(from)) {
            wanted = files.map(f -> f.getFileName().toString()).filter(n -> n.endsWith(".jar")).collect(Collectors.toSet());
        }
        for (String name : wanted) Os.copyIfDifferent(from.resolve(name), to.resolve(name));
        List<Path> present;
        try (Stream<Path> files = Files.list(to)) {
            present = files.toList();
        }
        for (Path file : present) {
            String name = file.getFileName().toString();
            if (name.endsWith(".jar") && !wanted.contains(name)) Files.delete(file);
        }
    }

    static String instanceSettings(String name, Path java) {
        StringBuilder text = new StringBuilder("[General]\nConfigVersion=1.3\nInstanceType=OneSix\niconKey=default\nname=" + name + "\n");
        text.append("OverrideMemory=true\nMinMemAlloc=512\nMaxMemAlloc=3072\nPermGen=128\n");
        text.append("OverrideWindow=true\nLaunchMaximized=false\nMinecraftWinWidth=640\nMinecraftWinHeight=360\n");
        text.append("OverrideConsole=true\nShowConsole=false\nAutoCloseConsole=true\nShowConsoleOnError=false\n");
        if (java != null) {
            text.append("OverrideJavaLocation=true\nAutomaticJava=false\nIgnoreJavaCompatibility=true\nJavaPath=")
                .append(quoteSetting(slashes(java))).append('\n');
        }
        return text.toString();
    }

    private static String quoteSetting(String value) {
        return value.matches("[^,;=\"]*") ? value : "\"" + value.replace("\"", "\\\"") + "\"";
    }

    static String botConfig(String template, int serverPort, int apiPort, String apiKey, String relay) {
        Map<String, Object> config = Json.parseObject(template);
        Json.object(config.get("server")).put("port", serverPort);
        Json.object(config.get("api")).put("port", apiPort);
        Json.object(config.get("api")).put("authKey", apiKey);
        for (String role : List.of("llm", "taskLlm")) Json.object(config.get(role)).put("acpCommand", relay);
        return Json.pretty(config);
    }

    /** javaw has no input or output on Windows, which the connection to the AI needs. */
    private static Path consoleJava(Path java) {
        return java.getFileName().toString().equalsIgnoreCase("javaw.exe") ? java.resolveSibling("java.exe") : java;
    }

    static String slashes(Path path) {
        return path.toString().replace('\\', '/');
    }

    /** Everything that belongs to one world: the world itself and what the bot remembers of it. */
    void deleteWorld() throws IOException {
        if (!Files.exists(folder.resolve(MARKER))) throw new IOException("this is not the bot's instance: " + folder);
        Os.deleteTree(world());
        Os.deleteTree(game().resolve("mindcraft/bot-state.json"));
        try (Stream<Path> maps = Files.exists(game().resolve("baritone")) ? Files.list(game().resolve("baritone")) : Stream.empty()) {
            for (Path map : maps.toList()) if (Files.isDirectory(map)) Os.deleteTree(map);
        }
    }
}
