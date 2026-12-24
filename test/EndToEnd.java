package mcai;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Runs the real start script of this system from start to finish, with Mojang's real server.
 * Only Prism, the game's window and the AI are stand-ins. Arguments: the project, the folder with
 * the release files, and a folder with the test classes.
 */
public final class EndToEnd {
    private static Path project;
    private static Path work;
    private static Path home;
    private static Path prism;
    private static Path results;
    private static Map<String, String> environment;
    private static int steps;
    private static String typed = "";

    private EndToEnd() {}

    public static void main(String[] arguments) throws Exception {
        project = Path.of(arguments[0]).toAbsolutePath();
        Path release = Path.of(arguments[1]).toAbsolutePath();
        Path classes = Path.of(arguments[2]).toAbsolutePath();
        // Spaces and accents, because real user names have them.
        work = Files.createTempDirectory("mc ai t\u00e9st ").toRealPath();
        home = work.resolve("home");
        prism = Files.createDirectories(work.resolve("Portable Prism/UserData"));
        results = Files.createDirectories(work.resolve("out"));
        String java = Path.of(System.getProperty("java.home"), "bin", Os.WINDOWS ? "java.exe" : "java").toString();
        environment = new java.util.HashMap<>(Map.of("MINECRAFT_AI_HOME", home.toString(), "MINECRAFT_AI_ASSETS",
            Os.WINDOWS ? release.toString() : "file://" + release, "MINECRAFT_AI_PRISM", wrapper("Portable Prism/prismlauncher", "FakePrism"),
            "MINECRAFT_AI_CLI", wrapper("ai", "FakeAi"), "FAKE_JAVA", java, "FAKE_CLASSES", classes.toString(),
            "FAKE_OUT", results.toString(), "ANTHROPIC_API_KEY", "must-not-be-used", "MINECRAFT_AI_ALLOW_ROOT", "1"));
        environment.put("MINECRAFT_AI_CODEX", wrapper("terra", "FakeAi"));
        environment.put("OPENAI_API_KEY", "must-not-be-used");
        boolean passed = false;
        try {
            all();
            passed = true;
            System.out.println("All " + steps + " steps passed");
        } finally {
            if (!passed) evidence();
            run("stop");
            if (passed) Os.deleteTree(work);
        }
        System.exit(passed ? 0 : 1);
    }

    private static String wrapper(String name, String main) throws IOException {
        Files.createDirectories(work.resolve(name).getParent());
        if (Os.WINDOWS) {
            Path file = work.resolve(name + ".cmd");
            Files.writeString(file, "@\"%FAKE_JAVA%\" -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp \"%FAKE_CLASSES%\" mcai." + main + " %*\r\n");
            return file.toString();
        }
        Path file = work.resolve(name);
        Files.writeString(file, "#!/bin/sh\nexec \"$FAKE_JAVA\" -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp \"$FAKE_CLASSES\" mcai." + main + " \"$@\"\n");
        if (!file.toFile().setExecutable(true)) throw new IOException("could not make " + file + " executable");
        return file.toString();
    }

    private static void all() throws Exception {
        Path instances = Files.createDirectories(prism.resolve("instances"));
        accounts("{\"type\":\"MSA\",\"active\":true,\"profile\":{\"name\":\"MainPlayer\"}}");
        expect(run().contains("needs two accounts"), "detects the portable accounts file and explains a missing second account");
        accounts("{\"type\":\"MSA\",\"active\":true,\"profile\":{\"name\":\"MainPlayer\"}}", "{\"type\":\"MSA\",\"profile\":{\"name\":\"Spare\"}}",
            "{\"type\":\"Offline\",\"profile\":{\"name\":\"BotFriend\"}}");
        expect(run().contains("No account name was typed"), "says so when it cannot ask");
        expect(Files.exists(home.resolve("error-report.txt")), "an error leaves a report");
        environment.put("FAKE_SIGNED_OUT", "1");
        typed = "Nobody\nmainplayer\nMainPlayer\nMainPlayer\nSpare\nBotFriend\n";
        String asked = run();
        expect(asked.contains("There is no account called \"Nobody\""), "refuses an account that does not exist");
        expect(asked.contains("did you mean MainPlayer?"), "names must be exact");
        expect(asked.contains("You and the bot need different accounts"), "refuses the same account for both");
        expect(asked.contains("Choose an offline Prism Launcher account"), "requires an offline account for the bot");
        expect(asked.contains("Remembered."), "accepts the right names");
        expect(asked.contains("not signed in"), "explains a missing sign-in");
        environment.remove("FAKE_SIGNED_OUT");

        Path extras = Files.createDirectories(prism.resolve("Additional Instances"));
        Files.writeString(prism.resolve("prismlauncher.cfg"), "[General]\nAdditionalInstanceDirs=[\"Additional Instances\"]\n");
        Path mine = Files.createDirectories(extras.resolve("My own pack"));
        Files.writeString(mine.resolve("instance.cfg"), "[General]\nname=My own pack\nlastLaunchTime=5\n");
        Files.writeString(mine.resolve("mmc-pack.json"), "{\"components\":[{\"uid\":\"net.minecraft\",\"version\":\"26.3\"}],\"formatVersion\":1}");
        Path world = Files.createDirectories(mine.resolve("minecraft/saves/Precious"));
        Files.writeString(world.resolve("level.dat"), "do not touch");

        Path older = Files.createDirectories(instances.resolve("Older Pack"));
        Files.writeString(older.resolve("instance.cfg"), "name=Older Pack\n");
        Files.writeString(older.resolve("mmc-pack.json"), "{\"components\":[{\"uid\":\"net.minecraft\",\"version\":\"1.21.8\"}]}");

        Path foreignPlayer = Files.createDirectories(instances.resolve(BotInstance.PLAYER_ID));
        Path foreignCfg = foreignPlayer.resolve("instance.cfg");
        Files.writeString(foreignCfg, "name=Unrelated existing instance\n");
        new Settings(home).set("playerInstance", mine.toString());
        String originalPack = read(mine.resolve("instance.cfg"));
        expect(run().contains("No instance was selected"), "a closed input exits before opening a world");
        expect(Files.notExists(instances.resolve(BotInstance.ID)), "cancelling the picker starts no bot");
        String originalCli = environment.remove("MINECRAFT_AI_CLI");
        Path cli = Path.of(wrapper("Provider shims/claude", "FakeAi"));
        Path rejected = Files.createDirectories(work.resolve("Outdated CLI"));
        Path rejectedCli = rejected.resolve(Os.WINDOWS ? "claude.cmd" : "claude");
        Files.writeString(rejectedCli, Os.WINDOWS ? "@exit /b 1\r\n" : "#!/bin/sh\nexit 1\n");
        if (!Os.WINDOWS && !rejectedCli.toFile().setExecutable(true)) throw new IOException("could not make the test shim executable");
        environment.put("PNPM_HOME", cli.getParent().toString());
        environment.put("PATH", rejected + java.io.File.pathSeparator + System.getenv("PATH"));
        typed = "99\nwrong\n0\n";
        String first = run();
        expect(Plan.load(home.resolve("run/plan.json")).cli().equals(cli), "skips a signed-out PATH entry and finds a signed-in shim outside PATH");
        environment.remove("PNPM_HOME");
        environment.remove("PATH");
        environment.put("MINECRAFT_AI_CLI", originalCli);
        expect(first.contains("0. Minecraft AI (you)") && first.contains("1. My own pack") && !first.contains("Older Pack"),
            "lists the dedicated option and compatible Prism instances");
        expect(first.contains("Enter a number from 0 to 1."), "invalid numbers and text keep the picker open");
        expect(first.contains("Ready."), "starts");
        expect(first.contains("You:  MainPlayer") && first.contains("Bot:  BotFriend"), "the right account for each");
        Path player = instances.resolve(BotInstance.PLAYER_ID + "-2");
        expect(first.contains(player.getFileName().toString()) && Files.isRegularFile(player.resolve(BotInstance.PLAYER_MARKER))
            && Files.isRegularFile(player.resolve("mmc-pack.json")), "creates a dedicated player instance beside existing packs");
        expect(!read(player.resolve("instance.cfg")).contains("-javaagent"), "the player client remains visible");
        same(originalPack, read(mine.resolve("instance.cfg")), "an older saved instance is never launched");
        same("name=Unrelated existing instance\n", read(foreignCfg), "an unrelated folder at the default name is left alone");
        Path bot = instances.resolve(BotInstance.ID);
        expect(count(bot.resolve("minecraft/mods")) == 4 && count(bot.resolve("libraries")) == 8 && count(bot.resolve("patches")) == 4,
            "the bot's instance has the bundled parts");
        expect(read(bot.resolve("instance.cfg")).contains("OverrideJavaArgs=true")
            && read(bot.resolve("instance.cfg")).contains("-javaagent:ai/" + BotInstance.HEADLESS_AGENT)
            && Files.isRegularFile(bot.resolve("minecraft/ai").resolve(BotInstance.HEADLESS_AGENT)), "the bot alone gets the bundled headless renderer");
        Map<String, Object> config = Json.parseObject(read(bot.resolve("minecraft/config/mindcraft.json")));
        expect(Json.object(config.get("llm")).get("budget") == null && Json.object(config.get("taskLlm")).get("budget") == null,
            "Mindcraft's independent hourly cap stays disabled");
        Path botWorld = bot.resolve("minecraft/server/world");
        expect(Files.exists(botWorld.resolve("level.dat")), "the world is inside the bot's instance");

        waitFor(() -> Files.exists(results.resolve("answers.txt")), "the bot talks to the AI");
        same("CHECK \u00e9  -> 12\n!wait()|end_turn|7\nCHECK \u00e9  -> 12\n!wait()|end_turn|7\n", read(results.resolve("answers.txt")),
            "answers arrive, without email addresses, also after the AI steps out of its role");
        Map<String, Object> ai = Json.parseObject(read(results.resolve("ai.json")));
        String instructions = Json.string(ai.get("instructions"), "");
        expect(instructions.contains("TEST ROLE") && instructions.contains("MainPlayer") && !instructions.contains("{{"), "instructions are filled in");
        List<Object> given = Json.list(ai.get("arguments"));
        expect(given.get(given.indexOf("--tools") + 1).equals("") && given.get(given.indexOf("--effort") + 1).equals("high"), "the AI has no tools and thinks hard");
        expect(ai.get("key") == null, "a paid API key is never passed on");

        String status = run("status");
        expect(status.contains("Bot:     in the world") && status.contains("You:     in the world") && status.contains("testing"), "status");
        String already = run();
        expect(already.contains("Already running") && !already.contains("Instance number"), "a second start rejoins without prompting");
        say("/gamemode creative");
        waitFor(() -> told("MainPlayer is now in Creative mode"), "the bot hears about the game mode");
        expect(run("watch").contains("bot's eyes"), "watch");
        waitFor(() -> told("MainPlayer is now in Spectator mode"), "watch puts the player in spectator mode");

        // The bot's memory of this world must go together with the world.
        Path memory = bot.resolve("minecraft/mindcraft/bot-state.json");
        Path map = bot.resolve("minecraft/baritone/127.0.0.1/map.bin");
        Files.createDirectories(memory.getParent());
        Files.createDirectories(map.getParent());
        Files.writeString(memory, "{}");
        Files.writeString(map, "x");
        Files.writeString(botWorld.resolve("old-world"), "x");
        say("newnew please");
        Os.sleep(3000);
        expect(Files.exists(botWorld.resolve("old-world")), "only the exact word deletes the world");
        say("newnew");
        waitFor(() -> !Files.exists(botWorld.resolve("old-world")), "newnew deletes the world");
        waitFor(() -> run("status").contains("State:   Playing") && run("status").contains("You:     in the world"), "everyone is in the new world");
        expect(Files.exists(botWorld.resolve("level.dat")) && !Files.exists(memory) && !Files.exists(map), "a new world without old memories");
        expect(Files.exists(bot.resolve("minecraft/baritone/settings.txt")), "settings stay");

        Files.writeString(botWorld.resolve("this-world"), "x");
        expect(run("stop").contains("Closed."), "stop");
        expect(run("status").contains("Not running"), "nothing is left running");
        expect(Os.javaProcesses().values().stream().noneMatch(line -> line.contains("FakeGame") || line.contains("minecraft.ai=server")), "no games or servers are left");

        accounts("{\"type\":\"Offline\",\"profile\":{\"name\":\"Another\"}}", "{\"type\":\"Offline\",\"profile\":{\"name\":\"BotFriend\"}}",
            "{\"type\":\"MSA\",\"active\":true,\"profile\":{\"name\":\"MainPlayer\"}}");
        environment.put("MINECRAFT_AI_ASSETS", Os.WINDOWS ? "C:\\gone" : "file:///gone");
        typed = "1\n";
        String again = run();
        expect(again.contains("Ready.") && again.contains("Bot:  BotFriend"), "starts again without any download, with the same bot");
        expect(Files.exists(botWorld.resolve("this-world")), "the world is still there");
        expect(again.contains("Prism instance: My own pack") && !originalPack.equals(read(mine.resolve("instance.cfg"))),
            "launches the explicitly selected existing instance");
        expect(Files.isRegularFile(player.resolve(BotInstance.PLAYER_MARKER)) && Files.notExists(instances.resolve(BotInstance.PLAYER_ID + "-3")),
            "keeps the existing dedicated player instance available");
        environment.put("FAKE_API_LOGIN", "1");
        expect(run("switch-codex").contains("not signed in"), "rejects API-key sign-in");
        expect(run("status").contains("Haiku 5.5") && run("status").contains("Playing"), "failed switch leaves the current game running");
        environment.remove("FAKE_API_LOGIN");

        Files.deleteIfExists(results.resolve("answers.txt"));
        String terra = run("switch-codex");
        expect(terra.contains("Reopening the same world") && terra.contains("Ready.")
            && terra.contains("Prism instance: My own pack") && !terra.contains("Instance number"),
            "switches provider while keeping the selected instance without prompting");
        expect(run("status").contains("GPT-6.1 Terra") && Files.exists(botWorld.resolve("this-world")), "Terra runs in the same world");
        waitFor(() -> Files.exists(results.resolve("answers.txt")) && read(results.resolve("answers.txt")).contains("Terra: !wait()|end_turn|3"),
            "the bot gets a Terra move and usage");
        Map<String, Object> request = Json.parseObject(read(results.resolve("terra.json")));
        List<Object> flags = Json.list(request.get("arguments"));
        expect(flags.get(flags.indexOf("--model") + 1).equals("gpt-6.1-terra") && flags.contains("model_reasoning_effort=medium"),
            "selects the exact Terra model and medium effort");
        expect(flags.containsAll(List.of("computer_use", "shell_tool", "view_image", "web_search=disabled", "--ignore-user-config"))
            && request.get("key") == null, "Terra disables desktop, image and shell tools and ignores API keys");
        expect(Json.string(request.get("instructions"), "").contains("TEST ROLE")
            && Json.string(request.get("prompt"), "").contains("STEP OUT")
            && Json.string(request.get("prompt"), "").contains("Terra: !wait()"), "keeps the game role and prior turn");
        expect(run("switch-codex").contains("Selected GPT-6.1 Terra") && run("status").contains("Playing"), "repeating a switch keeps playing");
        expect(run("switch-claude").contains("Ready.") && run("status").contains("Haiku 5.5"), "switches back to Haiku");
        expect(run("stop").contains("Closed."), "stop again");
        typed = "\n";
        String remembered = run();
        expect(remembered.contains("Enter for 1") && remembered.contains("Prism instance: My own pack"),
            "Enter reuses the last selected instance at the next start");
        expect(run("stop").contains("Closed."), "stops after the remembered selection");
        expect(run("switch-codex").contains("Selected GPT-6.1 Terra") && run("status").contains("Not running"), "switching while stopped only saves a preference");
        expect(run("switch-claude").contains("Selected Haiku 5.5") && Files.exists(botWorld.resolve("this-world")), "restores Haiku while stopped");
        same("do not touch", read(world.resolve("level.dat")), "the player's own worlds are untouched");
    }

    // ---- helpers ---------------------------------------------------------------------------------------------

    private interface Check {
        boolean ok() throws Exception;
    }

    private static void accounts(String... accounts) throws IOException {
        Files.writeString(prism.resolve("accounts.json"), "{\"accounts\":[" + String.join(",", accounts) + "],\"formatVersion\":3}");
    }

    private static void say(String text) throws Exception {
        Os.write(results.resolve("say.txt"), text);
        waitFor(() -> !Files.exists(results.resolve("say.txt")), "saying " + text);
    }

    private static boolean told(String text) throws IOException {
        Path file = results.resolve("told.txt");
        return Files.exists(file) && read(file).contains(text);
    }

    private static String read(Path file) throws IOException {
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    private static long count(Path folder) throws IOException {
        try (Stream<Path> files = Files.list(folder)) {
            return files.count();
        }
    }

    private static void expect(boolean ok, String what) {
        if (!ok) throw new AssertionError("FAILED: " + what);
        steps++;
        System.out.println("ok  " + what);
    }

    private static void same(String expected, String actual, String what) {
        if (!expected.equals(actual)) System.out.println("expected: " + expected + "\nactual:   " + actual);
        expect(expected.equals(actual), what);
    }

    private static void waitFor(Check check, String what) throws Exception {
        long end = System.currentTimeMillis() + 180_000;
        while (!check.ok()) {
            if (System.currentTimeMillis() > end) expect(false, what);
            Os.sleep(300);
        }
        expect(true, what);
    }

    /** Runs the start script the way a person would, and returns what it prints. */
    private static String run(String... arguments) throws Exception {
        List<String> command = new ArrayList<>(Os.WINDOWS
            ? List.of("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", project.resolve("minecraftai.ps1").toString())
            : List.of("sh", project.resolve("minecraftai.sh").toString()));
        command.addAll(List.of(arguments));
        Path log = Files.createTempFile(work, "run", ".log");
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile());
        Path input = Files.createTempFile(work, "typed", ".txt");
        Files.writeString(input, typed);
        typed = "";
        builder.redirectInput(input.toFile());
        builder.environment().remove("FAKE_SIGNED_OUT");
        builder.environment().putAll(environment);
        Process process = builder.start();
        if (!process.waitFor(10, TimeUnit.MINUTES)) {
            process.destroyForcibly();
            throw new AssertionError("the script hangs: " + String.join(" ", arguments));
        }
        String text = new String(Files.readAllBytes(log), StandardCharsets.UTF_8);
        if (arguments.length == 0) System.out.println(text.indent(4).stripTrailing());
        return text;
    }

    private static void evidence() throws IOException {
        List<Path> files = new ArrayList<>();
        for (Path folder : List.of(home.resolve("run"), results, prism.resolve("instances/Minecraft-AI/minecraft/server/logs"))) {
            if (!Files.isDirectory(folder)) continue;
            try (Stream<Path> found = Files.list(folder)) {
                files.addAll(found.filter(f -> f.toString().matches(".*\\.(txt|log)")).toList());
            }
        }
        for (Path file : files) {
            String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            System.out.println("==== " + file.getFileName() + "\n" + text.substring(Math.max(0, text.length() - 3000)));
        }
    }
}
