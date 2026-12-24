package mcai;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Collects what is needed to find a problem into one file, without passwords, keys or personal names. */
final class Report {
    private static final int TAIL = 12_000;
    private static final Pattern SECRET = Pattern.compile("(?i)((?:token|key|secret|password|authorization|accessToken)\"?\\s*[:=]\\s*\"?)(?:Bearer )?[^\\s\",}]+");
    private static final Pattern LONG_KEY = Pattern.compile("\\b(?:[0-9a-f]{32,}|eyJ[\\w.-]{20,})\\b");
    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+");

    private Report() {}

    static Path write(Path home, String what) {
        StringBuilder out = new StringBuilder("minecraft-ai " + Main.VERSION + " error report, " + LocalDateTime.now().withNano(0) + "\n\n");
        out.append("Problem: ").append(what).append("\n\nSystem: ").append(System.getProperty("os.name")).append(' ')
            .append(System.getProperty("os.version")).append(", Java ").append(System.getProperty("java.version")).append('\n');
        if (!Os.WINDOWS) out.append(tail(Path.of("/etc/os-release"), 600)).append('\n');
        Path run = home.resolve("run");
        section(out, "Background program", run.resolve("log.txt"));
        try {
            Plan plan = Plan.load(run.resolve("plan.json"));
            out.append("\nPrism: ").append(String.join(" ", plan.prismCommand())).append(plan.sandboxed() ? " (Flatpak)" : "").append(", data in ")
                .append(plan.prismData()).append('\n');
            Path game = plan.botInstance().game();
            section(out, "Minecraft server", plan.botInstance().server().resolve("logs/latest.log"));
            section(out, "The bot's Minecraft", game.resolve("logs/latest.log"));
            section(out, "Your Minecraft", plan.playerFolder().resolve("minecraft/logs/latest.log"));
        } catch (IOException | IllegalArgumentException e) {
            out.append("\n(It never got as far as starting the game.)\n");
        }
        Path file = home.resolve("error-report.txt");
        Os.write(file, clean(out.toString()));
        return file;
    }

    private static void section(StringBuilder out, String title, Path file) {
        out.append("\n======== ").append(title).append(" ========\n").append(tail(file, TAIL)).append('\n');
    }

    private static String tail(Path file, int size) {
        try {
            String text = new String(Files.readAllBytes(file), java.nio.charset.StandardCharsets.UTF_8);
            return text.length() > size ? "...\n" + text.substring(text.length() - size) : text;
        } catch (IOException e) {
            return "(no such file)";
        }
    }

    static String clean(String text) {
        String safe = SECRET.matcher(text).replaceAll("$1<hidden>");
        safe = LONG_KEY.matcher(safe).replaceAll("<hidden>");
        safe = EMAIL.matcher(safe).replaceAll("<hidden>");
        String home = Os.USER_HOME.toString();
        for (String path : List.of(home, home.replace('\\', '/'), home.replace("\\", "\\\\"))) {
            safe = safe.replaceAll("(?i)" + Pattern.quote(path), Matcher.quoteReplacement("~"));
        }
        return safe;
    }
}
