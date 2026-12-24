package mcai;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** The signed-in AI command-line program on this computer. Only its own sign-in is used, never an API key. */
final class AiCli {
    enum Provider {
        CLAUDE("claude", "claude-haiku-5-5", "high", "Haiku 5.5 (high effort)"),
        CODEX("codex", "gpt-6.1-terra", "medium", "GPT-6.1 Terra (medium effort)");

        final String program;
        final String model;
        final String effort;
        final String label;

        Provider(String program, String model, String effort, String label) {
            this.program = program;
            this.model = model;
            this.effort = effort;
            this.label = label;
        }

        static Provider saved(String value) {
            for (Provider provider : values()) if (provider.program.equals(value)) return provider;
            throw new Problem("Unknown AI provider in settings: " + value);
        }
    }

    private AiCli() {}

    static List<Path> candidates(Provider provider) {
        String variable = overrideVariable(provider);
        if (Os.env(variable) != null) {
            Path override = Os.environmentPath(variable);
            return override != null && Os.isExecutable(override) ? List.of(override.toAbsolutePath().normalize()) : List.of();
        }

        List<Path> folders = new ArrayList<>();
        if (provider == Provider.CODEX) Os.addFolder(folders, "CODEX_INSTALL_DIR", "");
        Os.addFolder(folders, "XDG_BIN_HOME", "");
        Os.addFolder(folders, "NVM_BIN", "");
        Os.addFolder(folders, "PNPM_HOME", "");
        Os.addFolder(folders, "VOLTA_HOME", "bin");
        Os.addFolder(folders, "BUN_INSTALL", "bin");
        Os.addFolder(folders, "npm_config_prefix", Os.WINDOWS ? "" : "bin");
        for (String path : List.of(".local/bin", ".npm-global/bin", ".local/share/pnpm", ".volta/bin", ".bun/bin")) {
            folders.add(Os.USER_HOME.resolve(path));
        }
        if (Os.WINDOWS) {
            Os.addFolder(folders, "APPDATA", "npm");
            if (provider == Provider.CODEX) Os.addFolder(folders, "LOCALAPPDATA", "Programs/OpenAI/Codex/bin");
            Os.addFolder(folders, "NVM_SYMLINK", "");
            Os.addFolder(folders, "LOCALAPPDATA", "Microsoft/WinGet/Links");
            Os.addFolder(folders, "ProgramFiles", "WinGet/Links");
            Os.addFolder(folders, "ChocolateyInstall", "bin");
            Os.addFolder(folders, "SCOOP", "shims");
            folders.add(Os.USER_HOME.resolve("scoop/shims"));
        } else {
            folders.add(Path.of("/usr/local/bin"));
            Path nvm = Os.environmentPath("NVM_DIR");
            if (nvm == null) nvm = Os.USER_HOME.resolve(".nvm");
            Path nodeVersions = nvm.resolve("versions/node");
            if (Files.isDirectory(nodeVersions)) {
                try (var versions = Files.list(nodeVersions)) {
                    versions.sorted(Comparator.comparingLong(AiCli::nodeVersion).reversed()).limit(16)
                        .map(version -> version.resolve("bin")).forEach(folders::add);
                } catch (IOException ignored) {
                    // A version manager directory can be removed while scanning it.
                }
            }
        }
        return Os.findPrograms(provider.program, folders);
    }

    private static long nodeVersion(Path folder) {
        String name = folder.getFileName().toString();
        if (!name.matches("v[0-9]{1,4}\\.[0-9]{1,4}\\.[0-9]{1,4}")) return -1;
        String[] parts = name.substring(1).split("\\.");
        return Long.parseLong(parts[0]) * 100_000_000 + Long.parseLong(parts[1]) * 10_000 + Long.parseLong(parts[2]);
    }

    private static String overrideVariable(Provider provider) {
        return provider == Provider.CODEX ? "MINECRAFT_AI_CODEX" : "MINECRAFT_AI_CLI";
    }

    static Path require(Provider provider) {
        List<Path> found = candidates(provider);
        if (found.isEmpty()) {
            String variable = overrideVariable(provider);
            if (Os.env(variable) != null) throw new Problem(variable + " does not point to an executable file.");
            throw new Problem("The AI program \"" + provider.program + "\" is not installed or on PATH. Set "
                + variable + " if it is installed in a custom location.");
        }
        for (Path program : found) {
            if (signedIn(provider, program)) return program;
        }
        String login = provider == Provider.CODEX ? " login" : " auth login";
        throw new Problem("The AI program is not signed in with a supported subscription. Run:\n  "
            + provider.program + login + "\nthen run this again.");
    }

    private static boolean signedIn(Provider provider, Path program) {
        try {
            Path out = Files.createTempFile("minecraft-ai", ".out");
            try {
                List<String> command = provider == Provider.CODEX ? codex(program) : new ArrayList<>(List.of(program.toString()));
                command.addAll(provider == Provider.CODEX ? List.of("login", "status") : List.of("auth", "status", "--json"));
                ProcessBuilder builder = cliProcess(new ProcessBuilder(command), program)
                    .redirectInput(Os.nullDevice()).redirectOutput(out.toFile());
                if (provider == Provider.CODEX) builder.redirectErrorStream(true);
                else builder.redirectError(ProcessBuilder.Redirect.DISCARD);
                Process process = builder.start();
                if (!process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                    return false;
                }
                if (process.exitValue() != 0) return false;
                String response = Files.readString(out);
                if (provider == Provider.CODEX) {
                    return response.lines().anyMatch(line -> line.strip().equals("Logged in using ChatGPT"));
                }
                Map<String, Object> status = Json.parseObject(response);
                return Boolean.TRUE.equals(status.get("loggedIn"))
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

    private static List<String> codex(Path program) {
        return new ArrayList<>(List.of(program.toString(), "-c", "forced_login_method=chatgpt",
            "-c", "model_provider=openai"));
    }

    /** Removes everything that could switch the program to paid API use or to another session's settings. */
    static ProcessBuilder clean(ProcessBuilder builder) {
        Map<String, String> environment = builder.environment();
        List<String> keep = List.of("CLAUDE_CODE_GIT_BASH_PATH");
        environment.keySet().removeIf(name -> {
            String upper = name.toUpperCase(java.util.Locale.ROOT);
            if (keep.contains(upper)) return false;
            if (upper.equals("CODEX_HOME")) return false;
            return upper.startsWith("OPENAI_") || upper.startsWith("CODEX_") || upper.startsWith("ANTHROPIC_") || upper.startsWith("CLAUDE_CODE_") || upper.equals("CLAUDECODE")
                || upper.equals("CLAUDE_CONFIG_DIR") || upper.equals("CLAUDE_EFFORT") || upper.equals("CLAUDE_PID");
        });
        return builder;
    }

    private static ProcessBuilder cliProcess(ProcessBuilder builder, Path program) {
        clean(builder);
        Path folder = program.getParent();
        // npm wrapper scripts can use Node from the same version-manager directory.
        if (Os.isExecutable(folder.resolve(Os.WINDOWS ? "node.exe" : "node"))) {
            Map<String, String> environment = builder.environment();
            String path = environment.get("PATH");
            environment.put("PATH", path == null ? folder.toString() : folder + java.io.File.pathSeparator + path);
        }
        return builder;
    }

    /** No tools, no settings, no connectors: it can only answer with text. */
    static ProcessBuilder conversation(Provider provider, Path program, Path instructions, Path folder) {
        if (provider == Provider.CODEX) {
            List<String> command = codex(program);
            command.addAll(List.of("-a", "never", "exec", "--json", "--ephemeral", "--ignore-user-config", "--ignore-rules",
                "--skip-git-repo-check", "--sandbox", "read-only", "--model", provider.model,
                "-c", "model_reasoning_effort=" + provider.effort, "-c", "web_search=disabled", "-c", "mcp_servers={}",
                "-c", "model_instructions_file=" + instructions.toAbsolutePath()));
            for (String feature : List.of("shell_tool", "unified_exec", "apps", "plugins", "multi_agent", "hooks",
                    "fast_mode", "view_image", "image_generation", "computer_use", "goals", "request_permissions_tool")) {
                command.addAll(List.of("--disable", feature));
            }
            command.add("-");
            return cliProcess(new ProcessBuilder(command), program).directory(folder.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD);
        }
        ProcessBuilder builder = new ProcessBuilder(program.toString(), "-p", "--input-format", "stream-json", "--output-format",
            "stream-json", "--verbose", "--model", provider.model, "--effort", provider.effort, "--system-prompt-file", instructions.toString(),
            "--tools", "", "--strict-mcp-config", "--setting-sources", "", "--no-session-persistence");
        cliProcess(builder, program);
        for (String extra : List.of("ATTACHMENTS", "CLAUDE_MDS", "CURRENT_DATE", "ENVIRONMENT_INFO", "AUTO_MEMORY")) {
            builder.environment().put("CLAUDE_CODE_DISABLE_" + extra, "1"); // the game is all it needs to know about
        }
        return builder.directory(folder.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD);
    }
}
