package mcai;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The commands you can type. */
public final class Main {
    static final String VERSION = "1.1.2";
    private static final String USAGE = """
        Usage: minecraftai [command]

          (nothing)   open the world: the bot joins, then your own Minecraft
          stop        save the world and close everything this opened
          status      show what is running
          switch-codex  use GPT-6.1 Terra
          switch-claude use Haiku 5.5 at high effort
          watch       put you in spectator mode, looking through the bot's eyes
          newnew      DELETE the world for good and start a new one (or type newnew in the game chat)
          accounts    choose your account and the bot's account again
          logs        follow the log
          report      write an error report file
        """;

    private Main() {}

    public static void main(String[] arguments) {
        Path home = Path.of(System.getProperty("mcai.home"));
        Path source = Path.of(System.getProperty("mcai.source"));
        String command = arguments.length == 0 ? "start" : arguments[0];
        try {
            switch (command) {
                case "start" -> start(home, source);
                case "accounts" -> accounts(home);
                case "report" -> System.out.println("Error report: " + Report.write(home, "asked for by hand"));
                case "stop", "kill" -> stop(home);
                case "status" -> status(home);
                case "switch-codex" -> switchProvider(home, source, AiCli.Provider.CODEX);
                case "switch-claude" -> switchProvider(home, source, AiCli.Provider.CLAUDE);
                case "watch" -> watch(home);
                case "newnew" -> newWorld(home);
                case "logs" -> logs(home);
                case "daemon" -> Daemon.run(home);
                case "version" -> System.out.println("minecraft-ai " + VERSION);
                case "help", "-h", "--help" -> System.out.print(USAGE);
                default -> {
                    System.out.print("Unknown command: " + command + "\n\n" + USAGE);
                    System.exit(2);
                }
            }
        } catch (Problem e) {
            fail(home, command, e.getMessage(), null);
        } catch (IOException | RuntimeException e) {
            fail(home, command, "Something went wrong: " + e, e);
        }
    }

    private static void fail(Path home, String command, String message, Exception unexpected) {
        System.out.flush();
        System.out.println("\nError: " + message);
        if (command.equals("start") || command.equals("newnew") || command.equals("accounts") || unexpected != null) {
            StringBuilder what = new StringBuilder(command + ": " + message);
            if (unexpected != null) for (StackTraceElement line : unexpected.getStackTrace()) what.append("\n    at ").append(line);
            try {
                System.out.println("\nDetails are in: " + Report.write(home, what.toString()));
            } catch (RuntimeException e) {
                System.out.println("(The error report could not be written: " + e.getMessage() + ")");
            }
        }
        System.exit(1);
    }

    private static BufferedReader terminalInput() {
        return new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
    }

    private static void accounts(Path home) {
        if (ask(home, "status") != null) throw new Problem("Close the game first, with: stop");
        Accounts.Choice chosen = new Accounts(Prism.find().accounts(), new Settings(home), terminalInput()).choose(true);
        System.out.println("You:  " + chosen.player() + "\nBot:  " + chosen.bot());
    }

    private static AiCli.Provider provider(Settings settings) {
        return AiCli.Provider.saved(settings.get("aiProvider", "claude"));
    }

    private static void switchProvider(Path home, Path source, AiCli.Provider target) throws IOException {
        AiCli.require(target);
        Settings settings = new Settings(home);
        Map<String, Object> running = ask(home, "status");
        if (running != null && !target.label.equals(running.get("model"))) {
            if (Boolean.TRUE.equals(running.get("busy"))) {
                throw new Problem("Wait for the current world operation to finish before switching.");
            }
            String playerInstance = Plan.load(home.resolve("run/plan.json")).playerSelection();
            stop(home);
            if (ask(home, "status") != null) throw new Problem("The current game is still closing. Try again.");
            settings.set("aiProvider", target.program);
            System.out.println("Selected " + target.label + ". Reopening the same world.");
            start(home, source, playerInstance);
        } else {
            settings.set("aiProvider", target.program);
            System.out.println("Selected " + target.label + ".");
        }
    }

    private static void start(Path home, Path source) throws IOException {
        start(home, source, null);
    }

    private static void start(Path home, Path source, String resumeInstance) throws IOException {
        if (ask(home, "status") != null) {
            System.out.println("Already running.");
            ask(home, "join");
            follow(home);
            return;
        }
        Files.createDirectories(home.resolve("run"));
        checkFiles(source);
        Prism prism = Prism.find();
        Settings settings = new Settings(home);
        BufferedReader input = terminalInput();
        Accounts.Choice chosen = new Accounts(prism.accounts(), settings, input).choose(false);
        AiCli.Provider provider = provider(settings);
        Path cli = AiCli.require(provider);
        Path java = Path.of(System.getProperty("java.home"), "bin", Os.WINDOWS ? "java.exe" : "java");

        Path instances = prism.instancesFolder();
        Path windowed = java.resolveSibling(Os.WINDOWS ? "javaw.exe" : "java");
        String remembered = settings.get("playerInstance", "");
        List<Prism.PlayerInstance> options = prism.compatibleInstances(instances);
        Prism.PlayerInstance selected;
        if (resumeInstance == null) {
            selected = chooseInstance(options, instances, remembered, input);
        } else if (BotInstance.ownsPlayer(instances.resolve(resumeInstance))) {
            selected = null;
            remembered = resumeInstance;
        } else {
            selected = options.stream().filter(option -> option.selectionKey(instances).equals(resumeInstance)).findFirst()
                .orElseThrow(() -> new Problem("The previous player instance is unavailable. Run minecraftai to choose another."));
        }
        String playerInstance = selected == null
            ? BotInstance.installPlayer(source, instances, remembered, windowed, prism.flatpak) : selected.launchId();
        Path playerFolder = selected == null ? instances.resolve(playerInstance) : selected.folder();
        String selectionKey = selected == null ? playerInstance : selected.selectionKey(instances);
        String playerName = selected == null ? "Minecraft AI (you)" : selected.name();

        BotInstance instance = new BotInstance(source, instances);
        if (!prism.games(instance.folder).isEmpty()) {
            System.out.println("Closing a bot left over from last time...");
            Os.close(prism.games(instance.folder), 20);
        }
        int serverPort = settings.port("serverPort", 25585);
        int apiPort = settings.port("dashboardPort", 8091);
        String apiKey = settings.secret("dashboardKey");
        instance.install(windowed, prism.flatpak, serverPort, apiPort, apiKey);
        settings.set("playerInstance", selectionKey);

        System.out.println("You:  " + chosen.player() + "   (Prism instance: " + playerName + ", folder " + playerFolder.getFileName() + ")");
        System.out.println("Bot:  " + chosen.bot() + "   (Prism instance: Minecraft AI)");
        System.out.println("By playing you accept the Minecraft EULA: https://aka.ms/MinecraftEULA\n");

        new Plan(source, java, instances, prism.data, prism.command, prism.flatpak, chosen.bot(), chosen.player(), playerInstance, playerFolder,
            serverPort, apiPort, apiKey, cli, provider)
            .save(home.resolve("run").resolve("plan.json"));
        startDaemon(home, source, windowed);
        follow(home);
    }

    /** Returns null for the dedicated player instance. */
    private static Prism.PlayerInstance chooseInstance(List<Prism.PlayerInstance> options, Path instances, String remembered, BufferedReader input) throws IOException {
        int defaultChoice = 0;
        System.out.println("\nChoose your Prism instance (Minecraft " + BotInstance.MINECRAFT + "):");
        System.out.println("  0. Minecraft AI (you) — dedicated instance");
        for (int i = 0; i < options.size(); i++) {
            Prism.PlayerInstance option = options.get(i);
            String key = option.selectionKey(instances);
            String folder = option.name().equals(key) ? "" : " [" + key + "]";
            System.out.println("  " + (i + 1) + ". " + option.name() + folder);
            if (key.equals(remembered)) defaultChoice = i + 1;
        }
        while (true) {
            System.out.print("Instance number [Enter for " + defaultChoice + "]: ");
            System.out.flush();
            String line = input.readLine();
            if (line == null) throw new Problem("No instance was selected. Run minecraftai in a terminal to choose one.");
            try {
                int choice = line.isBlank() ? defaultChoice : Integer.parseInt(line.strip());
                if (choice == 0) return null;
                if (choice > 0 && choice <= options.size()) return options.get(choice - 1);
            } catch (NumberFormatException ignored) {
                // A user can retry with one of the displayed numbers.
            }
            System.out.println("Enter a number from 0 to " + options.size() + ".");
        }
    }

    /** Checks the bundled files, so a broken download is noticed here and not inside the game. */
    private static void checkFiles(Path source) throws IOException {
        for (String line : Files.readAllLines(source.resolve("vendor/SHA256SUMS"))) {
            if (line.isBlank()) continue;
            Path file = source.resolve("vendor").resolve(line.substring(66).strip());
            if (!Files.isRegularFile(file) || !Os.hash(file, "SHA-256").equals(line.substring(0, 64))) {
                throw new Problem("A bundled file is missing or damaged: " + file + "\nDelete " + source + " and run this again.");
            }
        }
    }

    private static void startDaemon(Path home, Path source, Path java) throws IOException {
        Path log = home.resolve("run").resolve("log.txt");
        if (Files.exists(log)) Files.move(log, log.resolveSibling("log.old.txt"), StandardCopyOption.REPLACE_EXISTING);
        List<String> command = new ArrayList<>();
        // A session of its own, so closing the terminal does not close the world.
        if (!Os.WINDOWS && Os.findProgram("setsid", List.of(Path.of("/usr/bin"))) != null) command.add("setsid");
        command.addAll(List.of(java.toString(), "-Xmx256m", "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dmcai.home=" + home,
            "-Dmcai.source=" + source, "-jar", source.resolve("minecraft-ai.jar").toString(), "daemon"));
        Process process = new ProcessBuilder(command).directory(home.toFile()).redirectInput(Os.nullDevice())
            .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        for (int i = 0; i < 150; i++) {
            if (ask(home, "status") != null) return;
            if (!process.isAlive() && process.exitValue() != 0) break;
            Os.sleep(200);
        }
        throw new Problem("The background program did not start. Its log:\n" + Files.readString(log));
    }

    private static void follow(Path home) {
        String shown = "";
        while (true) {
            Map<String, Object> status = ask(home, "status");
            if (status == null) throw new Problem("The background program stopped. See: " + home.resolve("run").resolve("log.txt"));
            String phase = Json.string(status.get("phase"), "");
            String problem = Json.string(status.get("problem"), "");
            boolean busy = Boolean.TRUE.equals(status.get("busy"));
            if (busy && !phase.equals(shown)) {
                System.out.println(phase + "...");
                shown = phase;
            }
            if (!busy) {
                if (!problem.isEmpty()) throw new Problem(problem);
                System.out.println("Dashboard: http://127.0.0.1:" + status.get("dashboardPort") + "/");
                System.out.println("\nReady. Talk to the bot in the game chat, for example: player, get some wood\n"
                    + "Type newnew in the chat for a new world (this deletes the old one for good).\n"
                    + "To save and close everything, run this again with: stop");
                return;
            }
            Os.sleep(500);
        }
    }

    private static void stop(Path home) {
        long pid = daemonPid(home);
        if (ask(home, "stop") == null) {
            System.out.println("Nothing is running.");
            return;
        }
        System.out.println("Saving the world and closing everything...");
        for (int i = 0; i < 600 && ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false); i++) Os.sleep(200);
        System.out.println("Closed.");
    }

    private static long daemonPid(Path home) {
        try {
            return Json.number(Json.parseObject(Files.readString(home.resolve("run").resolve("daemon.json"))).get("pid"), -1);
        } catch (IOException | IllegalArgumentException e) {
            return -1;
        }
    }

    private static void status(Path home) {
        Map<String, Object> status = ask(home, "status");
        if (status == null) {
            System.out.println("Not running.");
            System.out.println("AI:      " + provider(new Settings(home)).label);
            return;
        }
        System.out.println("State:   " + status.get("phase"));
        System.out.println("AI:      " + status.getOrDefault("model", "Haiku 5.5 (high effort)"));
        System.out.println("Dashboard: http://127.0.0.1:" + status.get("dashboardPort") + "/");
        System.out.println("World:   " + (Boolean.TRUE.equals(status.get("server")) ? "open" : "closed"));
        System.out.println("Bot:     " + (Boolean.TRUE.equals(status.get("bot")) ? "in the world" : "not in the world"));
        System.out.println("You:     " + (Boolean.TRUE.equals(status.get("friend")) ? "in the world" : "not in the world"));
        Map<String, Object> details = Json.object(status.get("details"));
        if (!details.isEmpty()) {
            System.out.println("Health:  " + details.get("health") + "/20, food " + details.get("food") + "/20, " + details.get("biome") + ", " + details.get("time"));
            System.out.println("Doing:   " + details.get("action") + " - " + details.get("objective"));
        }
        if (status.get("paused") != null) System.out.println("Paused:  " + status.get("paused"));
        String problem = Json.string(status.get("problem"), "");
        if (!problem.isEmpty()) System.out.println("Problem: " + problem);
    }

    private static void watch(Path home) {
        Map<String, Object> answer = ask(home, "watch");
        if (answer == null) throw new Problem("Nothing is running. Start it first.");
        if (!Boolean.TRUE.equals(answer.get("ok"))) throw new Problem("You are not in the world yet.");
        System.out.println("You are looking through the bot's eyes. Press Shift to fly freely; change back with /gamemode.");
    }

    private static void newWorld(Path home) {
        Map<String, Object> answer = ask(home, "newnew");
        if (answer == null) throw new Problem("Nothing is running. Start it first.");
        if (!Boolean.TRUE.equals(answer.get("ok"))) throw new Problem("Still busy. Try again in a moment.");
        follow(home);
    }

    private static void logs(Path home) throws IOException {
        Path log = home.resolve("run").resolve("log.txt");
        if (!Files.exists(log)) throw new Problem("There is no log yet.");
        try (RandomAccessFile file = new RandomAccessFile(log.toFile(), "r")) {
            byte[] buffer = new byte[8192];
            do {
                for (int n; (n = file.read(buffer)) > 0; ) System.out.write(buffer, 0, n);
                System.out.flush();
                Os.sleep(500);
            } while (ask(home, "status") != null);
        }
    }

    /** Sends one question to the background program; null when it is not running. */
    static Map<String, Object> ask(Path home, String want) {
        Path info = home.resolve("run").resolve("daemon.json");
        if (!Files.exists(info)) return null;
        try {
            Map<String, Object> daemon = Json.parseObject(Files.readString(info));
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(InetAddress.ofLiteral("127.0.0.1"), (int) Json.number(daemon.get("port"), 0)), 2000);
                socket.setSoTimeout(15_000);
                socket.getOutputStream().write((Json.write(Json.of("token", daemon.get("token"), "want", want)) + "\n").getBytes(StandardCharsets.UTF_8));
                String answer = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8)).readLine();
                return answer == null ? null : Json.parseObject(answer);
            }
        } catch (IOException | IllegalArgumentException e) {
            return null;
        }
    }
}
