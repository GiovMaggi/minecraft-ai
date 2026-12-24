package mcai;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * Lets the game mod talk to the AI program. The mod speaks the Agent Client Protocol (JSON-RPC lines);
 * each of its sessions becomes one running conversation with the program.
 */
final class AiBridge {
    private static final int MAX_CONVERSATIONS = 6;
    private static final int MAX_STORY = 40_000;
    private static final long LIMIT_PAUSE_MS = 10 * 60_000L;

    private static final Pattern MOVE = Pattern.compile("![A-Za-z]\\w*\\(");
    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+");

    /** What the mod sends, taken apart: the rules of the role, and the actual message. */
    record Prompt(String role, String message) {
        /**
         * The mod packs its rules and the conversation into one text. The rules belong in the real
         * instructions; left inside a message, the AI rightly distrusts them.
         */
        static Prompt of(String text) {
            int start = text.startsWith("[") ? 0 : text.indexOf("\n[") + 1;
            boolean wrapped = text.startsWith("You are driven") || text.startsWith("New messages since");
            if (!wrapped || start <= 0) return new Prompt("", text);
            String body = text.substring(start).stripTrailing();
            if (body.endsWith("[assistant]")) body = body.substring(0, body.length() - "[assistant]".length()).stripTrailing();
            if (!body.startsWith("[system]\n")) return new Prompt("", body);
            int end = body.length();
            for (String next : List.of("\n[user]\n", "\n[assistant]\n", "\n[tool result")) {
                int at = body.indexOf(next);
                if (at >= 0) end = Math.min(end, at);
            }
            String message = body.substring(end).strip();
            return new Prompt(body.substring("[system]\n".length(), end), message.isEmpty() ? "Begin." : message);
        }

        boolean expectsMove() {
            return MOVE.matcher(role).find();
        }
    }

    /** Starts one conversation process. */
    interface Starter {
        Process start(Path instructions) throws IOException;
    }

    private final Starter starter;
    private final boolean singleTurn;
    private final UnaryOperator<String> instructions;
    private final Consumer<String> onPause;
    private final Path folder;
    private final Map<String, Conversation> conversations = new ConcurrentHashMap<>();
    private final AtomicLong ids = new AtomicLong();
    private volatile long pausedUntil;
    private volatile String pauseReason = "";

    AiBridge(Path folder, boolean singleTurn, Starter starter, UnaryOperator<String> instructions, Consumer<String> onPause) {
        this.folder = folder;
        this.singleTurn = singleTurn;
        this.starter = starter;
        this.instructions = instructions;
        this.onPause = onPause;
    }

    String pause() {
        return System.currentTimeMillis() < pausedUntil ? pauseReason : null;
    }

    void close() {
        conversations.values().forEach(Conversation::end);
        conversations.clear();
    }

    /** Serves one connection from the mod until it closes. */
    void serve(BufferedReader in, BufferedWriter out) throws IOException {
        List<String> mine = java.util.Collections.synchronizedList(new ArrayList<>());
        try {
            for (String line; (line = in.readLine()) != null; ) {
                if (line.isBlank()) continue;
                Map<String, Object> message;
                try {
                    message = Json.parseObject(line);
                } catch (IllegalArgumentException e) {
                    Log.info("Unreadable message from the mod: " + e.getMessage());
                    continue;
                }
                String method = Json.string(message.get("method"), "");
                Map<String, Object> params = Json.object(message.get("params"));
                Object id = message.get("id");
                switch (method) {
                    case "initialize" -> reply(out, id, Json.of("protocolVersion", 1, "agentCapabilities",
                        Json.of("loadSession", false, "promptCapabilities", Json.of("image", false)),
                        "agentInfo", Json.of("name", "minecraft-ai", "version", Main.VERSION), "authMethods", List.of()));
                    case "session/new" -> {
                        String session = "s" + ids.incrementAndGet();
                        makeRoom();
                        conversations.put(session, new Conversation(session));
                        mine.add(session);
                        reply(out, id, Json.of("sessionId", session));
                    }
                    case "session/prompt" -> Thread.ofVirtual().start(() -> prompt(out, id, params));
                    case "session/cancel" -> {
                        Conversation conversation = conversations.remove(Json.string(params.get("sessionId"), ""));
                        if (conversation != null) conversation.end();
                    }
                    default -> {
                        if (id != null) fail(out, id, -32601, "Not supported: " + method);
                    }
                }
            }
        } finally {
            for (String session : List.copyOf(mine)) {
                Conversation conversation = conversations.remove(session);
                if (conversation != null) conversation.end();
            }
        }
    }

    private synchronized void makeRoom() {
        while (conversations.size() >= MAX_CONVERSATIONS) {
            Conversation oldest = conversations.values().stream().filter(c -> !c.busy)
                .min(Comparator.comparingLong(c -> c.lastUsed)).orElse(null);
            if (oldest == null) return;
            conversations.remove(oldest.id);
            oldest.end();
        }
    }

    private void prompt(BufferedWriter out, Object id, Map<String, Object> params) {
        String session = Json.string(params.get("sessionId"), "");
        StringBuilder text = new StringBuilder();
        for (Object part : Json.list(params.get("prompt"))) {
            Map<String, Object> block = Json.object(part);
            if ("text".equals(block.get("type"))) text.append(Json.string(block.get("text"), ""));
        }
        try {
            Conversation conversation = conversations.get(session);
            // The mod starts a new session, with the whole story so far, when it gets this error.
            if (conversation == null) throw new IOException("unknown session");
            String paused = pause();
            if (paused != null) throw new IOException(paused);
            Answer answer = conversation.ask(text.toString());
            String said = answer.text.replaceAll("\\s+", " ");
            Log.info("AI (" + session + "): " + (said.length() > 600 ? said.substring(0, 600) + "..." : said));
            send(out, Json.of("jsonrpc", "2.0", "method", "session/update", "params", Json.of("sessionId", session, "update",
                Json.of("sessionUpdate", "agent_message_chunk", "content", Json.of("type", "text", "text", answer.text)))));
            reply(out, id, Json.of("stopReason", "end_turn", "usage", Json.of("inputTokens", answer.input, "outputTokens", answer.output)));
        } catch (IOException e) {
            Conversation broken = conversations.remove(session);
            if (broken != null) broken.end();
            Log.info("AI (" + session + ") failed: " + e.getMessage());
            if (pause() == null) Os.write(folder.resolve("last-failed-prompt.txt"), text.toString());
            fail(out, id, -32603, String.valueOf(e.getMessage()));
        }
    }

    private void limitReached(String message, long resetsAtSeconds) {
        long now = System.currentTimeMillis();
        long until = resetsAtSeconds * 1000 > now ? resetsAtSeconds * 1000 + 30_000 : now + LIMIT_PAUSE_MS;
        boolean first = now >= pausedUntil;
        pausedUntil = until;
        pauseReason = "Usage limit reached: " + message;
        if (first) {
            Log.info(pauseReason);
            onPause.accept(message);
        }
    }

    private static void reply(BufferedWriter out, Object id, Object result) {
        send(out, Json.of("jsonrpc", "2.0", "id", id, "result", result));
    }

    private static void fail(BufferedWriter out, Object id, int code, String message) {
        send(out, Json.of("jsonrpc", "2.0", "id", id, "error", Json.of("code", code, "message", message)));
    }

    private static void send(BufferedWriter out, Object message) {
        synchronized (out) {
            try {
                out.write(Json.write(message));
                out.write('\n');
                out.flush();
            } catch (IOException e) {
                Log.info("The mod closed the connection: " + e.getMessage());
            }
        }
    }

    private record Answer(String text, long input, long output) {}

    private final class Conversation {
        final String id;
        volatile long lastUsed = System.currentTimeMillis();
        volatile boolean busy;
        private final StringBuilder story = new StringBuilder();
        private Prompt role = new Prompt("", "");
        private volatile Process process;
        private BufferedReader reader;
        private BufferedWriter writer;
        private volatile boolean ended;

        Conversation(String id) {
            this.id = id;
        }

        synchronized Answer ask(String text) throws IOException {
            busy = true;
            try {
                Prompt prompt = Prompt.of(text);
                if (singleTurn ? !prompt.role.isBlank() : process == null) role = prompt;
                Answer answer = exchange(singleTurn ? story + prompt.message : prompt.message);
                if (role.expectsMove() && !MOVE.matcher(answer.text).find()) {
                    // It stepped out of its role. A fresh conversation with the same story does not.
                    Log.info("AI (" + id + ") answered without a move; starting it afresh");
                    quit();
                    process = null;
                    answer = exchange(story + prompt.message);
                }
                story.append(prompt.message).append("\n\n(your move)\n").append(answer.text).append("\n\n");
                if (story.length() > MAX_STORY) story.delete(0, story.length() - MAX_STORY);
                return new Answer(EMAIL.matcher(answer.text).replaceAll(""), answer.input, answer.output);
            } finally {
                lastUsed = System.currentTimeMillis();
                busy = false;
            }
        }

        private Answer exchange(String text) throws IOException {
            if (ended) throw new IOException("conversation ended");
            if (process == null) {
                Path file = folder.resolve("instructions-" + id + ".md");
                Os.write(file, instructions.apply(role.role));
                file.toFile().deleteOnExit();
                process = starter.start(file);
                if (ended) {
                    quit();
                    throw new IOException("conversation ended");
                }
                reader = process.inputReader(StandardCharsets.UTF_8);
                writer = process.outputWriter(StandardCharsets.UTF_8);
            }
            if (singleTurn) {
                try {
                    writer.write(text);
                    writer.close();
                    return readSingleTurn();
                } finally {
                    quit();
                    process = null;
                }
            }
            writer.write(Json.write(Json.of("type", "user", "message", Json.of("role", "user", "content", text))));
            writer.write('\n');
            writer.flush();
            return read();
        }

        private Answer read() throws IOException {
            StringBuilder said = new StringBuilder();
            long resets = 0;
            boolean rejected = false;
            for (String line; (line = reader.readLine()) != null; ) {
                Map<String, Object> event;
                try {
                    event = Json.parseObject(line);
                } catch (IllegalArgumentException e) {
                    continue; // a plain warning between the messages
                }
                switch (Json.string(event.get("type"), "")) {
                    case "assistant" -> {
                        for (Object part : Json.list(Json.object(event.get("message")).get("content"))) {
                            Map<String, Object> block = Json.object(part);
                            if ("text".equals(block.get("type"))) said.append(Json.string(block.get("text"), ""));
                        }
                    }
                    case "rate_limit_event" -> {
                        Map<String, Object> limit = Json.object(event.get("rate_limit_info"));
                        resets = Json.number(limit.get("resetsAt"), 0);
                        rejected = "rejected".equals(limit.get("status"));
                    }
                    case "result" -> {
                        String result = Json.string(event.get("result"), said.toString());
                        if (Boolean.TRUE.equals(event.get("is_error"))) {
                            if (rejected || isLimit(result)) limitReached(result, resets);
                            throw new IOException(result.isBlank() ? "the AI program reported an error" : result);
                        }
                        Map<String, Object> usage = Json.object(event.get("usage"));
                        return new Answer(result, Json.number(usage.get("input_tokens"), 0), Json.number(usage.get("output_tokens"), 0));
                    }
                    default -> { }
                }
            }
            throw new IOException("the AI program ended unexpectedly");
        }

        private Answer readSingleTurn() throws IOException {
            String answer = "";
            String failure = "";
            for (String line; (line = reader.readLine()) != null; ) {
                Map<String, Object> event;
                try {
                    event = Json.parseObject(line);
                } catch (IllegalArgumentException e) {
                    continue;
                }
                switch (Json.string(event.get("type"), "")) {
                    case "item.completed" -> {
                        Map<String, Object> item = Json.object(event.get("item"));
                        if ("agent_message".equals(item.get("type"))) answer = Json.string(item.get("text"), "");
                    }
                    case "error" -> failure = Json.string(event.get("message"), failure);
                    case "turn.failed" -> {
                        failure = Json.string(Json.object(event.get("error")).get("message"), failure);
                        if (isLimit(failure)) limitReached(failure, 0);
                        throw new IOException(failure.isBlank() ? "the AI turn failed" : failure);
                    }
                    case "turn.completed" -> {
                        Map<String, Object> usage = Json.object(event.get("usage"));
                        return new Answer(answer, Json.number(usage.get("input_tokens"), 0), Json.number(usage.get("output_tokens"), 0));
                    }
                    default -> { }
                }
            }
            if (isLimit(failure)) limitReached(failure, 0);
            throw new IOException(failure.isBlank() ? "the AI program ended unexpectedly" : failure);
        }

        void end() {
            ended = true;
            quit();
            folder.resolve("instructions-" + id + ".md").toFile().delete();
        }

        private void quit() {
            Process running = process;
            if (running != null) {
                running.descendants().forEach(ProcessHandle::destroy);
                running.destroy();
            }
        }
    }

    static boolean isLimit(String message) {
        String text = message.toLowerCase(java.util.Locale.ROOT);
        return text.contains("too many requests") || text.contains("quota exceeded") || text.contains("limit") && (text.contains("hit your") || text.contains("reached") || text.contains("usage") || text.contains("rate") || text.contains("retry"));
    }

}
