package mcai;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

/** Runs in the background while you play: the server, the connection to the AI and the chat commands. */
final class Daemon {
    private static final long FIRST_START_MS = 20 * 60_000L;

    private final Path home;
    private final Plan plan;
    private final Prism prism;
    private final BotInstance bot;
    private final Messages messages;
    private final AiBridge ai;
    private final String controlToken = Settings.randomKey();
    private final String aiToken = Settings.randomKey();
    private final CountDownLatch finished = new CountDownLatch(1);
    private final AtomicBoolean changing = new AtomicBoolean(true);
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private volatile GameServer server;
    private volatile CountDownLatch ready = new CountDownLatch(1);
    private volatile String phase = "Starting";
    private volatile String problem = "";
    private volatile boolean stopping;
    private volatile String friendMode = "";
    private volatile List<Long> startedPlayer = List.of();
    private long lastRestart;

    private Daemon(Path home, Plan plan) throws IOException {
        this.home = home;
        this.plan = plan;
        this.prism = plan.prism();
        this.bot = plan.botInstance();
        this.messages = new Messages(home.resolve("last-messages.json"));
        String playbook = Files.readString(plan.source().resolve("assets/playbook.md"));
        Path work = Files.createDirectories(home.resolve("run").resolve("ai"));
        this.ai = new AiBridge(work, plan.provider() == AiCli.Provider.CODEX, file -> AiCli.conversation(plan.provider(), plan.cli(), file, work).start(),
            role -> messages.instructions(playbook, plan.friend(), role),
            reason -> tell("The AI's usage limit is reached, so the bot pauses and carries on by itself later. (" + reason + ")"));
    }

    static void run(Path home) throws IOException {
        Daemon daemon = new Daemon(home, Plan.load(home.resolve("run").resolve("plan.json")));
        daemon.serve();
    }

    private void serve() throws IOException {
        Path info = home.resolve("run").resolve("daemon.json");
        try (ServerSocket socket = new ServerSocket()) {
            socket.bind(new InetSocketAddress(InetAddress.ofLiteral("127.0.0.1"), 0));
            Os.write(bot.link(), Json.write(Json.of("port", socket.getLocalPort(), "token", aiToken)));
            Os.ownerOnly(bot.link());
            Os.write(info, Json.write(Json.of("pid", ProcessHandle.current().pid(), "port", socket.getLocalPort(), "token", controlToken)));
            Os.ownerOnly(info);
            Runtime.getRuntime().addShutdownHook(new Thread(this::shutDown, "shutdown"));
            Thread.ofPlatform().daemon().name("connections").start(() -> accept(socket));
            Thread.ofPlatform().daemon().name("start").start(() -> change("start", this::startAll));
            Thread.ofPlatform().daemon().name("watch-bot").start(this::watchBot);
            finished.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            shutDown();
            Files.deleteIfExists(info);
        }
    }

    // ---- connections -----------------------------------------------------------------------------------------

    private void accept(ServerSocket socket) {
        while (!socket.isClosed()) {
            try {
                Socket client = socket.accept();
                Thread.ofPlatform().daemon().name("connection").start(() -> connection(client));
            } catch (IOException e) {
                if (!socket.isClosed()) Log.error("Accepting a connection", e);
            }
        }
    }

    private static boolean same(Object given, String expected) {
        return given instanceof String text
            && MessageDigest.isEqual(text.getBytes(StandardCharsets.UTF_8), expected.getBytes(StandardCharsets.UTF_8));
    }

    private void connection(Socket client) {
        try (client) {
            client.setTcpNoDelay(true);
            client.setSoTimeout(10_000);
            BufferedReader in = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
            BufferedWriter out = new BufferedWriter(new OutputStreamWriter(client.getOutputStream(), StandardCharsets.UTF_8));
            String first = in.readLine();
            if (first == null) return;
            Map<String, Object> hello = Json.parseObject(first);
            if (same(hello.get("token"), aiToken) && "ai".equals(hello.get("want"))) {
                client.setSoTimeout(0);
                ai.serve(in, out);
            } else if (same(hello.get("token"), controlToken)) {
                Object answer = control(Json.string(hello.get("want"), ""));
                out.write(Json.write(answer) + "\n");
                out.flush();
            }
        } catch (IOException | IllegalArgumentException e) {
            Log.info("A connection ended: " + e.getMessage());
        }
    }

    private Object control(String want) {
        switch (want) {
            case "status" -> {
                return Json.of("phase", phase, "problem", problem, "busy", changing.get(), "server", server != null && server.running(),
                    "dashboardPort", plan.apiPort(), "model", plan.provider().label, "bot", online(plan.bot()), "friend", online(plan.friend()), "paused", ai.pause(), "details", botStatus());
            }
            case "stop" -> {
                Thread.ofPlatform().name("stop").start(() -> {
                    shutDown();
                    finished.countDown();
                });
                return Json.of("ok", true);
            }
            case "newnew" -> {
                return Json.of("ok", begin("new world", this::newWorld));
            }
            case "watch" -> {
                if (!online(plan.friend())) return Json.of("ok", false);
                spectate();
                return Json.of("ok", true);
            }
            case "join" -> {
                return Json.of("ok", online(plan.friend()) || begin("join", this::openFriend));
            }
            default -> {
                return Json.of("ok", false);
            }
        }
    }

    // ---- starting, stopping, new worlds ----------------------------------------------------------------------

    private interface Step {
        void run() throws IOException;
    }

    private boolean begin(String what, Step step) {
        if (stopping || !changing.compareAndSet(false, true)) return false;
        Thread.ofPlatform().daemon().name(what).start(() -> change(what, step));
        return true;
    }

    private void change(String what, Step step) {
        try {
            problem = "";
            step.run();
        } catch (IOException | RuntimeException e) {
            if (stopping) return;
            problem = e instanceof Problem ? e.getMessage() : what + " failed: " + e;
            Log.error(what, e);
        } finally {
            changing.set(false);
        }
    }

    private void startAll() throws IOException {
        startServer();
        openBot();
        openFriend();
        phase = "Playing";
    }

    private void startServer() {
        phase = "Getting the Minecraft server";
        Path jar = home.resolve("cache").resolve("server-" + BotInstance.MINECRAFT + ".jar");
        GameServer.download(jar);
        if (stopping) return;
        phase = "Starting the world";
        ready = new CountDownLatch(1);
        GameServer fresh = new GameServer(bot.server(), plan.java(), this::happened);
        server = fresh;
        fresh.start(jar, plan.serverPort());
        long end = System.currentTimeMillis() + 5 * 60_000L;
        while (ready.getCount() > 0) {
            if (stopping) return;
            if (!fresh.running()) throw new Problem("The Minecraft server stopped while starting. Its log: " + bot.server().resolve("logs/latest.log"));
            if (System.currentTimeMillis() > end) throw new Problem("The Minecraft server took too long to start.");
            Os.sleep(200);
        }
        Log.info("World ready on 127.0.0.1:" + plan.serverPort());
    }

    private void openBot() {
        phase = "Opening the bot's Minecraft (the first time downloads the game, which takes a few minutes)";
        open(BotInstance.ID, bot.folder, plan.bot(), null);
    }

    private void openFriend() {
        if (online(plan.friend())) return;
        if (!prism.games(plan.playerFolder()).isEmpty()) {
            Log.info("Your Minecraft is already open; not touching it");
            phase = "Playing";
            problem = "Your Minecraft is already open. In it, go to Multiplayer > Direct Connection and join 127.0.0.1:" + plan.serverPort();
            return;
        }
        phase = "Opening your Minecraft";
        try {
            open(plan.playerInstance(), plan.playerFolder(), plan.friend(), "127.0.0.1:" + plan.serverPort());
            phase = "Playing";
        } finally {
            startedPlayer = prism.games(plan.playerFolder());
            if (stopping) closePlayer();
        }
    }

    /** Launches through Prism and waits until the player is in the world. */
    private void open(String instance, Path folder, String account, String address) {
        long asked = System.currentTimeMillis();
        long end = asked + FIRST_START_MS;
        int tries = 1;
        boolean seen = false;
        long goneSince = 0;
        prism.launch(instance, account, address);
        while (!online(account)) {
            if (stopping) return;
            Os.sleep(1000);
            long now = System.currentTimeMillis();
            boolean running = !prism.games(folder).isEmpty();
            if (running) {
                seen = true;
                goneSince = 0;
            } else if (seen) {
                if (goneSince == 0) goneSince = now;
                if (now - goneSince > 8000) {
                    throw new Problem("Minecraft (" + instance + ") closed before " + account + " joined. Its log: "
                        + folder.resolve("minecraft/logs/latest.log"));
                }
            } else if (tries < 5 && now - asked > 15_000L * tries && !launched(folder, asked)) {
                tries++; // Prism had not noticed the new instance yet
                Log.info("Asking Prism again to open " + instance);
                prism.launch(instance, account, address);
            }
            if (now > end) {
                throw new Problem(account + " did not join within 20 minutes. Look at Prism Launcher: it may be showing a question or an error.");
            }
        }
        Log.info(account + " is in the world");
    }

    private static boolean launched(Path folder, long since) {
        try {
            return Long.parseLong(Prism.setting(folder, "lastLaunchTime")) >= since - 2000;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private void newWorld() throws IOException {
        Log.info("New world: deleting the old one");
        phase = "Making a new world";
        say("Deleting this world and creating a new one...");
        closePlayer();
        stopWorld();
        if (server.running() || !prism.games(bot.folder).isEmpty()) throw new Problem("The old world is still open, so nothing was deleted.");
        bot.deleteWorld();
        friendMode = "";
        startAll();
    }

    private void closePlayer() {
        List<Long> started = startedPlayer;
        startedPlayer = List.of();
        Os.close(prism.games(plan.playerFolder()).stream().filter(started::contains).toList(), 20);
    }

    private void stopWorld() {
        GameServer old = server;
        if (old != null) old.stop();
        Os.sleep(500);
        Os.close(prism.games(bot.folder), 20);
    }

    private synchronized void shutDown() {
        if (stopping) return;
        stopping = true;
        phase = "Stopping";
        Log.info("Stopping");
        if (server != null) stopWorld();
        else Os.close(prism.games(bot.folder), 20);
        closePlayer();
        ai.close();
        Log.info("Stopped; the world is saved");
    }

    /** Reopens the bot after a crash, but not when someone closed its window on purpose. */
    private void watchBot() {
        long since = System.currentTimeMillis();
        while (!stopping) {
            Os.sleep(10_000);
            if (changing.get() || online(plan.bot()) || server == null || !server.running()) continue;
            if (!prism.games(bot.folder).isEmpty()) continue;
            long crash = newestCrash();
            if (crash <= since || System.currentTimeMillis() - lastRestart < 5 * 60_000L) continue;
            since = System.currentTimeMillis();
            lastRestart = since;
            Log.info("The bot's Minecraft crashed; opening it again");
            begin("restart", () -> {
                openBot();
                phase = "Playing";
            });
        }
    }

    private long newestCrash() {
        java.io.File[] reports = bot.game().resolve("crash-reports").toFile().listFiles();
        long newest = 0;
        if (reports != null) for (java.io.File report : reports) newest = Math.max(newest, report.lastModified());
        return newest;
    }

    // ---- what happens in the game ----------------------------------------------------------------------------

    private boolean online(String player) {
        GameServer current = server;
        return current != null && current.running() && current.online.contains(player);
    }

    private void happened(GameServer.Event event) {
        switch (event.kind()) {
            case "ready" -> ready.countDown();
            case "joined" -> {
                if (event.player().equals(plan.friend())) {
                    server.command("op " + plan.friend()); // you may run any command; the bot may not
                    server.command("data get entity " + plan.friend() + " playerGameType");
                } else if (event.player().equals(plan.bot()) && !friendMode.isEmpty()) {
                    Thread.ofVirtual().start(() -> {
                        Os.sleep(5000);
                        tellMode();
                    });
                }
            }
            case "mode" -> {
                if (!event.player().equals(plan.friend()) || event.text().equals(friendMode)) return;
                friendMode = event.text();
                Thread.ofVirtual().start(this::tellMode);
            }
            case "chat" -> {
                if (!event.player().equals(plan.friend())) return;
                messages.add(event.text());
                if (event.text().equals("newnew") && !begin("new world", this::newWorld)) say("Still busy, try again in a moment.");
            }
            default -> { }
        }
    }

    private void spectate() {
        String friend = plan.friend();
        server.command("gamemode spectator " + friend);
        server.command("tp " + friend + " " + plan.bot());
        server.command("spectate " + plan.bot() + " " + friend);
        server.command("data get entity " + friend + " playerGameType");
    }

    private void say(String text) {
        GameServer current = server;
        if (current != null) current.command("say " + text);
    }

    private void tell(String text) {
        say(text);
    }

    private void tellMode() {
        String mode = friendMode;
        String meaning = mode.equals("Spectator") ? "only watching, cannot take items" : "playing together with you";
        String body = Json.write(Json.of("sender", "SERVER", "message",
            "player, MODE INFO: " + plan.friend() + " is now in " + mode + " mode (" + meaning + ")."));
        for (int attempt = 0; attempt < 5 && !stopping; attempt++) {
            if (api("/api/chat", body) != null) return;
            Os.sleep(3000);
        }
    }

    private Object botStatus() {
        if (!online(plan.bot())) return null;
        String answer = api("/api/status", null);
        if (answer == null) return null;
        try {
            Map<String, Object> all = Json.parseObject(answer);
            Map<String, Object> some = Json.of();
            for (String key : List.of("health", "food", "action", "objective", "biome", "time")) some.put(key, all.get(key));
            return some;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private String api(String path, String body) {
        try {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + plan.apiPort() + path))
                .timeout(Duration.ofSeconds(5)).header("Authorization", "Bearer " + plan.apiKey());
            if (body != null) request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
            HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            return response.statusCode() == 200 ? response.body() : null;
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }
}
