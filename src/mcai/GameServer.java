package mcai;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Mojang's own server, reachable from this computer only. */
final class GameServer {
    static final String JAR_SHA1 = "33680f5f2ac32864d6d7cf5e56a705fdb3e05f4c";
    private static final String JAR_URL = "https://piston-data.mojang.com/v1/objects/" + JAR_SHA1 + "/server.jar";
    // Anchored, so nobody can fake one of these by typing it in the chat.
    private static final String START = "^\\[\\d\\d:\\d\\d:\\d\\d\\] \\[[^\\]]*/INFO\\]: ";
    private static final Pattern CHAT = Pattern.compile(START + "(?:\\[Not Secure\\] )?<([A-Za-z0-9_]{1,16})> (.*)$");
    private static final Pattern JOINED = Pattern.compile(START + "(?:System chat: )?([A-Za-z0-9_]{1,16}) joined the game$");
    private static final Pattern LEFT = Pattern.compile(START + "(?:System chat: )?([A-Za-z0-9_]{1,16}) left the game$");
    private static final Pattern MODE = Pattern.compile(START + "(?:System chat: )?\\[([A-Za-z0-9_]{1,16}): Set own game mode to ([A-Za-z]+) Mode\\]$");
    private static final Pattern MODE_DATA = Pattern.compile(START + "(?:System chat: )?([A-Za-z0-9_]{1,16}) has the following entity data: ([0-3])$");
    private static final Pattern READY = Pattern.compile(START + "Done \\([0-9.,]+s\\)!.*$");

    /** What happens in the game: kind is ready, joined, left, chat or mode. */
    record Event(String kind, String player, String text) {}

    final Set<String> online = ConcurrentHashMap.newKeySet();
    private final Path folder;
    private final Path java;
    private final Consumer<Event> listener;
    private Process process;
    private BufferedWriter console;

    GameServer(Path folder, Path java, Consumer<Event> listener) {
        this.folder = folder;
        this.java = java;
        this.listener = listener;
    }

    static Event parse(String line) {
        Matcher m = CHAT.matcher(line);
        if (m.matches()) return new Event("chat", m.group(1), m.group(2).strip());
        if ((m = JOINED.matcher(line)).matches()) return new Event("joined", m.group(1), "");
        if ((m = LEFT.matcher(line)).matches()) return new Event("left", m.group(1), "");
        if ((m = MODE.matcher(line)).matches()) return new Event("mode", m.group(1), m.group(2));
        if ((m = MODE_DATA.matcher(line)).matches()) {
            return new Event("mode", m.group(1), List.of("Survival", "Creative", "Adventure", "Spectator").get(Integer.parseInt(m.group(2))));
        }
        return READY.matcher(line).matches() ? new Event("ready", "", "") : null;
    }

    /** Downloads the server once; Mojang does not allow anyone else to hand it out. */
    static void download(Path jar) {
        if (Files.isRegularFile(jar) && Os.hash(jar, "SHA-1").equals(JAR_SHA1)) return;
        Path temp = jar.resolveSibling("server.jar.part");
        String problem = "";
        for (int attempt = 0; attempt < 3; attempt++) {
            if (attempt > 0) Os.sleep(2000L * attempt);
            try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build()) {
                Files.createDirectories(jar.getParent());
                HttpResponse<Path> response = client.send(HttpRequest.newBuilder(URI.create(JAR_URL))
                    .timeout(Duration.ofMinutes(10)).build(), HttpResponse.BodyHandlers.ofFile(temp));
                if (response.statusCode() != 200) {
                    problem = "status " + response.statusCode();
                } else if (!Os.hash(temp, "SHA-1").equals(JAR_SHA1)) {
                    problem = "the file arrived damaged";
                } else {
                    Files.move(temp, jar, StandardCopyOption.REPLACE_EXISTING);
                    return;
                }
            } catch (IOException e) {
                problem = String.valueOf(e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        throw new Problem("Could not download the Minecraft server from Mojang (" + problem + "). Check your internet connection.");
    }

    static String properties(int port) {
        return String.join("\n", "server-ip=127.0.0.1", "server-port=" + port, "online-mode=false", "enforce-secure-profile=false",
            "motd=Minecraft AI", "gamemode=survival", "difficulty=easy", "spawn-protection=0", "max-players=8", "view-distance=10",
            "simulation-distance=8", "white-list=false", "enable-rcon=false", "enable-query=false", "allow-flight=true",
            "level-name=world", "level-seed=", "pause-when-empty-seconds=60", "sync-chunk-writes=" + !Os.WINDOWS, "");
    }

    void start(Path jar, int port) {
        try {
            Files.createDirectories(folder);
            Files.writeString(folder.resolve("eula.txt"), "eula=true\n");
            Files.writeString(folder.resolve("server.properties"), properties(port));
            process = new ProcessBuilder(java.toString(), "-Xms512M", "-Xmx2G", "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8",
                "-Dstdin.encoding=UTF-8", "-Dminecraft.ai=server", "-jar", jar.toAbsolutePath().toString(), "nogui")
                .directory(folder.toFile()).redirectErrorStream(true).start();
            console = process.outputWriter(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new Problem("Could not start the Minecraft server: " + e.getMessage());
        }
        Process started = process;
        Thread.ofPlatform().daemon().name("server-log").start(() -> {
            try (BufferedReader reader = started.inputReader(StandardCharsets.UTF_8)) {
                for (String line; (line = reader.readLine()) != null; ) {
                    Event event = parse(line);
                    if (event == null) continue;
                    if (event.kind.equals("joined")) online.add(event.player);
                    if (event.kind.equals("left")) online.remove(event.player);
                    try {
                        listener.accept(event);
                    } catch (RuntimeException e) {
                        Log.error("Handling " + event, e);
                    }
                }
            } catch (IOException e) {
                Log.info("Server output ended: " + e.getMessage());
            }
            online.clear();
        });
    }

    boolean running() {
        return process != null && process.isAlive();
    }

    synchronized void command(String text) {
        if (!running()) return;
        try {
            console.write(text.replaceAll("[\\r\\n]+", " "));
            console.write('\n');
            console.flush();
        } catch (IOException e) {
            Log.info("Server console closed: " + e.getMessage());
        }
    }

    /** Saves the world and stops. */
    void stop() {
        if (!running()) return;
        command("stop");
        try {
            if (!process.waitFor(60, TimeUnit.SECONDS)) {
                Log.info("The server did not stop in time; ending it");
                process.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
