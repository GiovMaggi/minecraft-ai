package mcai;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/** The background program's log goes to a file; see "logs". */
final class Log {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss");

    private Log() {}

    static synchronized void info(String text) {
        System.out.println(LocalDateTime.now().format(TIME) + "  " + text);
        System.out.flush();
    }

    static void error(String what, Throwable e) {
        info("PROBLEM " + what + ": " + e);
    }
}
