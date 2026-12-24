package mcai;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The signed-in AI command-line program on this computer. Only its own sign-in is used, never an API key. */
final class AiCli {
    private static final String PROGRAM = "claude";
    static final String MODEL = "claude-haiku-5-5";
    static final String EFFORT = "high";
    private static final String INSTALL_LINUX = "curl -fsSL https://claude.ai/install.sh | bash";
    private static final String INSTALL_WINDOWS = "irm https://claude.ai/install.ps1 | iex";

    private AiCli() {}

    static Path find() {
        String override = Os.env("MINECRAFT_AI_CLI");
        if (override != null) return Path.of(override);
        List<Path> extra = new ArrayList<>(List.of(Os.USER_HOME.resolve(".local/bin"), Os.USER_HOME.resolve(".npm-global/bin")));
        if (Os.WINDOWS) {
            if (Os.env("APPDATA") != null) extra.add(Path.of(Os.env("APPDATA"), "npm"));
        } else {
            extra.add(Path.of("/usr/local/bin"));
        }
        return Os.findProgram(PROGRAM, extra);
    }

    static Path require() {
        Path program = find();
        if (program == null) {
            throw new Problem("The AI program \"" + PROGRAM + "\" is not installed. Install it with:\n  "
                + (Os.WINDOWS ? INSTALL_WINDOWS : INSTALL_LINUX) + "\nthen run \"" + PROGRAM + "\" once to sign in with your subscription, and run this again.");
        }
        if (!signedIn(program)) {
            throw new Problem("The AI program is not signed in with a supported subscription. Run:\n  " + PROGRAM + " auth login\nthen run this again.");
        }
        return program;
    }

    private static boolean signedIn(Path program) {
        try {
            Path out = Files.createTempFile("minecraft-ai", ".json");
            try {
                Process process = clean(new ProcessBuilder(program.toString(), "auth", "status", "--json"))
                    .redirectInput(Os.nullDevice()).redirectOutput(out.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
                if (!process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                    return false;
                }
                Map<String, Object> status = Json.parseObject(Files.readString(out));
                return process.exitValue() == 0 && Boolean.TRUE.equals(status.get("loggedIn"))
                    && "claude.ai".equals(status.get("authMethod")) && "firstParty".equals(status.get("apiProvider"))
                    && List.of("pro", "max", "ultra").contains(Json.string(status.get("subscriptionType"), ""));
            } finally {
                Files.deleteIfExists(out);
            }
        } catch (IOException | IllegalArgumentException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** Removes everything that could switch the program to paid API use or to another session's settings. */
    static ProcessBuilder clean(ProcessBuilder builder) {
        Map<String, String> environment = builder.environment();
        List<String> keep = List.of("CLAUDE_CODE_GIT_BASH_PATH");
        environment.keySet().removeIf(name -> {
            String upper = name.toUpperCase(java.util.Locale.ROOT);
            if (keep.contains(upper)) return false;
            return upper.startsWith("ANTHROPIC_") || upper.startsWith("CLAUDE_CODE_") || upper.equals("CLAUDECODE")
                || upper.equals("CLAUDE_CONFIG_DIR") || upper.equals("CLAUDE_EFFORT") || upper.equals("CLAUDE_PID");
        });
        return builder;
    }

    /** No tools, no settings, no connectors: it can only answer with text. */
    static ProcessBuilder conversation(Path program, Path instructions, Path folder) {
        ProcessBuilder builder = new ProcessBuilder(program.toString(), "-p", "--input-format", "stream-json", "--output-format",
            "stream-json", "--verbose", "--model", MODEL, "--effort", EFFORT, "--system-prompt-file", instructions.toString(),
            "--tools", "", "--strict-mcp-config", "--setting-sources", "", "--no-session-persistence");
        clean(builder);
        for (String extra : List.of("ATTACHMENTS", "CLAUDE_MDS", "CURRENT_DATE", "ENVIRONMENT_INFO", "AUTO_MEMORY")) {
            builder.environment().put("CLAUDE_CODE_DISABLE_" + extra, "1"); // the game is all it needs to know about
        }
        return builder.directory(folder.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD);
    }
}
