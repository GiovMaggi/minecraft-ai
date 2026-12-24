package mcai;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Everything the background program needs to know, worked out and checked before it starts. */
record Plan(Path source, Path java, Path instances, Path prismData, List<String> prismCommand, boolean sandboxed,
            String bot, String friend, String playerInstance, Path playerFolder, int serverPort, int apiPort, String apiKey,
            Path cli, AiCli.Provider provider) {

    void save(Path file) {
        Os.write(file, Json.pretty(Json.of("source", source.toString(), "java", java.toString(), "instances", instances.toString(),
            "prismData", prismData.toString(), "prismCommand", prismCommand, "sandboxed", sandboxed, "bot", bot, "friend", friend,
            "playerInstance", playerInstance, "playerFolder", playerFolder.toString(), "serverPort", serverPort, "apiPort", apiPort, "apiKey", apiKey, "cli", cli.toString(), "provider", provider.program)));
        Os.ownerOnly(file);
    }

    static Plan load(Path file) throws IOException {
        Map<String, Object> m = Json.parseObject(Files.readString(file));
        Path instances = path(m, "instances");
        String instance = text(m, "playerInstance");
        Path playerFolder = m.containsKey("playerFolder") ? path(m, "playerFolder") : instances.resolve(instance);
        return new Plan(path(m, "source"), path(m, "java"), instances, path(m, "prismData"),
            Json.list(m.get("prismCommand")).stream().map(String::valueOf).toList(), Boolean.TRUE.equals(m.get("sandboxed")),
            text(m, "bot"), text(m, "friend"), instance, playerFolder, (int) Json.number(m.get("serverPort"), 0),
            (int) Json.number(m.get("apiPort"), 0), text(m, "apiKey"), path(m, "cli"), AiCli.Provider.saved(Json.string(m.get("provider"), "claude")));
    }

    private static String text(Map<String, Object> m, String key) {
        String value = Json.string(m.get(key), "");
        if (value.isEmpty()) throw new IllegalArgumentException("missing " + key);
        return value;
    }

    private static Path path(Map<String, Object> m, String key) {
        return Path.of(text(m, key));
    }

    Prism prism() {
        return new Prism(prismData, prismCommand, sandboxed);
    }

    BotInstance botInstance() {
        return new BotInstance(source, instances);
    }

    String playerSelection() {
        return instances.equals(playerFolder.getParent()) ? playerFolder.getFileName().toString() : playerFolder.toString();
    }
}
