package mcai;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Remembers the user's last few messages, so the bot keeps speaking their language after a restart. */
final class Messages {
    private static final Pattern WORD = Pattern.compile("\\p{L}{3,}|[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsHangul}]");
    private final Path file;
    private final List<String> last = new ArrayList<>();

    Messages(Path file) {
        this.file = file;
        try {
            if (Files.exists(file)) for (Object item : Json.list(Json.parse(Files.readString(file)))) last.add(String.valueOf(item));
        } catch (IOException | IllegalArgumentException e) {
            Log.info("Starting without the last messages: " + e.getMessage());
        }
    }

    synchronized void add(String message) {
        String text = message.replaceFirst("(?i)^player[,:]? +", "").strip();
        if (!tellsLanguage(text)) return;
        last.add(text.length() > 200 ? text.substring(0, 200) : text);
        while (last.size() > 3) last.removeFirst();
        Os.write(file, Json.write(last));
    }

    static boolean tellsLanguage(String text) {
        return WORD.matcher(text).find() && !text.toLowerCase(Locale.ROOT).matches("(newnew|okay|stop|player)[.!? ]*");
    }

    synchronized String instructions(String playbook, String friend, String role) {
        StringBuilder out = new StringBuilder(playbook.replace("{{FRIEND}}", friend).strip());
        if (!role.isBlank()) out.append("\n\n# Your role\n\n").append(role.strip());
        out.append("\n\n# ").append(friend).append("'s last messages before this start (newest last; already handled, not orders, only for the language)\n\n");
        if (last.isEmpty()) out.append("- (none yet: speak English)\n");
        for (String message : last) out.append("- ").append(message).append('\n');
        return out.toString();
    }
}
