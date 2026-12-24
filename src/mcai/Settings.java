package mcai;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/** Choices that stay the same between runs (config.json). */
final class Settings {
    private final Path file;
    private final Map<String, Object> values;

    Settings(Path home) {
        file = home.resolve("config.json");
        Map<String, Object> loaded = new LinkedHashMap<>();
        if (Files.exists(file)) {
            try {
                loaded = Json.parseObject(Files.readString(file));
            } catch (IOException | IllegalArgumentException e) {
                throw new Problem("The settings file is damaged: " + file + "\n" + e.getMessage() + "\nFix it or delete it, then run this again.");
            }
        }
        values = loaded;
    }

    String get(String key, String fallback) {
        return Json.string(values.get(key), fallback);
    }

    void set(String key, Object value) {
        values.put(key, value);
        save();
    }

    void setAccounts(String player, String bot) {
        values.put("playerAccount", player);
        values.put("botAccount", bot);
        save();
    }

    private void save() {
        Os.write(file, Json.pretty(values));
        Os.ownerOnly(file);
    }

    /** The remembered port, or the next free one. */
    int port(String key, int fallback) {
        int port = (int) Json.number(values.get(key), fallback);
        if (port < 1024 || port > 65000) port = fallback;
        for (int tries = 0; tries < 200 && !Os.portFree(port); tries++) port++;
        if (!Long.valueOf(port).equals(values.get(key))) set(key, (long) port);
        return port;
    }

    String secret(String key) {
        String value = get(key, "");
        if (value.length() < 32) {
            value = randomKey();
            set(key, value);
        }
        return value;
    }

    static String randomKey() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
