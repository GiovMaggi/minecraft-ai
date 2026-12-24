package mcai;

import com.sun.net.httpserver.HttpServer;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Inflater;

/**
 * Stands in for Minecraft: really logs in to the real server and can chat, but draws nothing.
 * As the bot it also does what the mod does: it opens the dashboard and talks to the AI.
 */
public final class FakeGame {
    private static final int PROTOCOL = 777;
    private static int compression = -1;
    private static DataOutputStream out;

    private FakeGame() {}

    public static void main(String[] arguments) throws Exception {
        Path folder = Path.of(arguments[0]);
        String account = arguments[1];
        Path results = Path.of(System.getenv("FAKE_OUT"));
        Path config = folder.resolve("minecraft/config/mindcraft.json");
        boolean bot = Files.exists(config);
        int port;
        if (bot) {
            Map<String, Object> settings = Json.parseObject(Files.readString(config));
            port = (int) Json.number(Json.object(settings.get("server")).get("port"), 0);
            dashboard(Json.object(settings.get("api")), results);
            String command = Json.string(Json.object(settings.get("llm")).get("acpCommand"), "");
            Thread.ofPlatform().daemon().start(() -> talk(command, results));
        } else {
            port = Integer.parseInt(arguments[2].substring(arguments[2].lastIndexOf(':') + 1));
            Thread.ofPlatform().daemon().start(() -> chat(results.resolve("say.txt")));
        }
        play(port, account);
        System.exit(0);
    }

    private static void dashboard(Map<String, Object> api, Path results) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.ofLiteral("127.0.0.1"), (int) Json.number(api.get("port"), 0)), 0);
        server.createContext("/api/", exchange -> {
            boolean allowed = ("Bearer " + api.get("authKey")).equals(exchange.getRequestHeaders().getFirst("Authorization"));
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (allowed && exchange.getRequestURI().getPath().equals("/api/chat")) {
                Files.writeString(results.resolve("told.txt"), Json.parseObject(body).get("message") + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
            byte[] answer = "{\"health\":20.0,\"food\":20,\"action\":\"testing\",\"objective\":\"pass\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(allowed ? 200 : 401, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.start();
    }

    /** One conversation in the mod's own protocol, through the command from its settings. */
    private static void talk(String command, Path results) {
        try {
            java.util.ArrayList<String> words = new java.util.ArrayList<>();
            Matcher word = Pattern.compile("\"([^\"]*)\"|(\\S+)").matcher(command);
            while (word.find()) words.add(word.group(1) != null ? word.group(1) : word.group(2));
            Process process = new ProcessBuilder(words).redirectError(ProcessBuilder.Redirect.INHERIT).start();
            BufferedReader in = process.inputReader(StandardCharsets.UTF_8);
            BufferedWriter to = process.outputWriter(StandardCharsets.UTF_8);
            ask(in, to, 1, "initialize", Json.of("protocolVersion", 1));
            String session = Json.string(ask(in, to, 2, "session/new", Json.of("cwd", ".")).get("sessionId"), "");
            StringBuilder said = new StringBuilder();
            String first = "You are driven by a test.\n\n[system]\nTEST ROLE !wait()\n\n[user]\nHello \u00e9\n\n[assistant]\n";
            for (String text : List.of(first, "New messages since then.\n\n[user]\nSTEP OUT\n\n[assistant]\n")) {
                Map<String, Object> done = ask(in, to, 3, "session/prompt", Json.of("sessionId", session, "prompt", List.of(Json.of("type", "text", "text", text))));
                said.append(update).append('|').append(done.get("stopReason")).append('|').append(Json.object(done.get("usage")).get("outputTokens")).append('\n');
            }
            Os.write(results.resolve("answers.txt"), said.toString());
        } catch (IOException | RuntimeException e) {
            System.out.println("Talking to the AI failed: " + e);
        }
    }

    private static String update = "";

    private static Map<String, Object> ask(BufferedReader in, BufferedWriter to, int id, String method, Object params) throws IOException {
        to.write(Json.write(Json.of("jsonrpc", "2.0", "id", id, "method", method, "params", params)) + "\n");
        to.flush();
        for (String line; (line = in.readLine()) != null; ) {
            Map<String, Object> message = Json.parseObject(line);
            if ("session/update".equals(message.get("method"))) {
                Map<String, Object> change = Json.object(Json.object(message.get("params")).get("update"));
                update = Json.string(Json.object(change.get("content")).get("text"), "");
            } else if (message.containsKey("error")) {
                throw new IOException("error " + message.get("error"));
            } else {
                return Json.object(message.get("result"));
            }
        }
        throw new IOException("the relay closed");
    }

    /** Says whatever the test writes into the file, one line at a time. */
    private static void chat(Path file) {
        while (true) {
            try {
                Thread.sleep(200);
                if (!Files.exists(file) || out == null || !playing) continue;
                String text = Files.readString(file).strip();
                Files.delete(file);
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                DataOutputStream data = new DataOutputStream(bytes);
                if (text.startsWith("/")) {
                    text(data, text.substring(1));
                    send(7, bytes.toByteArray());
                    continue;
                }
                text(data, text);
                data.writeLong(System.currentTimeMillis());
                data.writeLong(0);
                data.writeBoolean(false);
                number(data, 0);
                data.write(new byte[3]);
                data.writeByte(0);
                send(9, bytes.toByteArray());
            } catch (IOException | InterruptedException e) {
                System.out.println("Chat: " + e);
            }
        }
    }

    private static volatile boolean playing;

    private static void play(int port, String account) throws IOException {
        try (Socket socket = new Socket(InetAddress.ofLiteral("127.0.0.1"), port)) {
            out = new DataOutputStream(socket.getOutputStream());
            DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(socket.getInputStream()));
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream data = new DataOutputStream(bytes);
            number(data, PROTOCOL);
            text(data, "127.0.0.1");
            data.writeShort(port);
            number(data, 2);
            send(0, bytes.toByteArray());
            bytes.reset();
            text(data, account);
            data.writeLong(0);
            data.writeLong(0);
            send(0, bytes.toByteArray());
            String state = "login";
            while (true) {
                DataInputStream packet = receive(in);
                int id = number(packet);
                switch (state + " " + id) {
                    case "login 0", "configuration 2", "play 32" -> {
                        System.out.println(account + " was disconnected in " + state);
                        return;
                    }
                    case "login 3" -> compression = number(packet);
                    case "login 2" -> {
                        send(3, new byte[0]);
                        state = "configuration";
                    }
                    case "configuration 15" -> {
                        send(7, packet.readAllBytes());
                    }
                    case "configuration 4" -> send(4, packet.readAllBytes());
                    case "configuration 5" -> send(5, packet.readAllBytes());
                    case "configuration 3" -> {
                        send(3, new byte[0]);
                        state = "play";
                        playing = true;
                        System.out.println(account + " is playing");
                    }
                    case "play 45" -> send(28, packet.readAllBytes());
                    case "play 62" -> send(45, packet.readAllBytes());
                    case "play 11" -> {
                        bytes.reset();
                        data.writeFloat(20f);
                        send(11, bytes.toByteArray());
                    }
                    default -> { }
                }
            }
        }
    }

    private static DataInputStream receive(DataInputStream in) throws IOException {
        byte[] body = new byte[number(in)];
        in.readFully(body);
        DataInputStream packet = new DataInputStream(new ByteArrayInputStream(body));
        if (compression < 0) return packet;
        int size = number(packet);
        if (size == 0) return packet;
        byte[] full = new byte[size];
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(packet.readAllBytes());
            int done = 0;
            while (done < size && !inflater.finished()) done += inflater.inflate(full, done, size - done);
        } catch (java.util.zip.DataFormatException e) {
            throw new IOException(e);
        } finally {
            inflater.end();
        }
        return new DataInputStream(new ByteArrayInputStream(full));
    }

    private static synchronized void send(int id, byte[] content) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream packet = new DataOutputStream(bytes);
        if (compression >= 0) number(packet, 0); // small enough to stay uncompressed
        number(packet, id);
        packet.write(content);
        ByteArrayOutputStream framed = new ByteArrayOutputStream();
        number(new DataOutputStream(framed), bytes.size());
        framed.write(bytes.toByteArray());
        out.write(framed.toByteArray());
        out.flush();
    }

    private static void number(DataOutputStream to, int value) throws IOException {
        int rest = value;
        while ((rest & ~0x7F) != 0) {
            to.writeByte((rest & 0x7F) | 0x80);
            rest >>>= 7;
        }
        to.writeByte(rest);
    }

    private static int number(DataInputStream from) throws IOException {
        int value = 0;
        for (int shift = 0; shift < 35; shift += 7) {
            int b = from.readUnsignedByte();
            value |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) return value;
        }
        throw new IOException("bad number");
    }

    private static void text(DataOutputStream to, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        number(to, bytes.length);
        to.write(bytes);
    }
}
