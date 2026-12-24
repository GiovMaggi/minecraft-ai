package mcai;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/** The few things that differ between Linux and Windows, plus file helpers. */
final class Os {
    static final boolean WINDOWS = System.getProperty("os.name").toLowerCase().startsWith("windows");
    static final Path USER_HOME = Path.of(System.getProperty("user.home"));

    private Os() {}

    static String env(String name) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? null : value;
    }

    /** Finds the first program on PATH or in one of the extra folders. */
    static Path findProgram(String name, List<Path> extraFolders) {
        return findPrograms(name, extraFolders).stream().findFirst().orElse(null);
    }

    static List<Path> findPrograms(String name, List<Path> extraFolders) {
        List<Path> folders = new ArrayList<>();
        String path = env("PATH");
        if (path == null) path = env("Path");
        if (path != null) {
            for (String folder : path.split(File.pathSeparator)) {
                if (folder.isBlank()) continue;
                try {
                    folders.add(Path.of(folder.replace("\"", "")));
                } catch (java.nio.file.InvalidPathException ignored) {
                    // a broken PATH entry is not our problem
                }
            }
        }
        folders.addAll(extraFolders);
        List<String> names = WINDOWS ? List.of(name + ".exe", name + ".cmd", name + ".bat") : List.of(name);
        var found = new LinkedHashSet<Path>();
        for (Path folder : folders) {
            for (String candidate : names) {
                Path file = folder.resolve(candidate).toAbsolutePath().normalize();
                if (isExecutable(file)) found.add(file);
            }
        }
        return List.copyOf(found);
    }

    static boolean isExecutable(Path file) {
        return Files.isRegularFile(file) && (WINDOWS || Files.isExecutable(file));
    }

    static Path environmentPath(String name) {
        String value = env(name);
        if (value == null) return null;
        try {
            return Path.of(value);
        } catch (java.nio.file.InvalidPathException e) {
            return null;
        }
    }

    static void addFolder(List<Path> folders, String variable, String relative) {
        Path base = environmentPath(variable);
        if (base != null) folders.add(base.resolve(relative));
    }

    /** Runs a short command and returns its output, or null when it fails or hangs. */
    static String output(int seconds, String... command) {
        Path log = null;
        try {
            log = Files.createTempFile("minecraft-ai", ".out");
            Process process = new ProcessBuilder(command).redirectErrorStream(false)
                .redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(log.toFile())
                .redirectInput(nullDevice()).start();
            if (!process.waitFor(seconds, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return null;
            }
            return process.exitValue() == 0 ? Files.readString(log, StandardCharsets.UTF_8) : null;
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            if (log != null) log.toFile().delete();
        }
    }

    static File nullDevice() {
        return new File(WINDOWS ? "NUL" : "/dev/null");
    }

    /** Command lines of this user's running Java programs, by process id. */
    static Map<Long, String> javaProcesses() {
        Map<Long, String> found = new LinkedHashMap<>();
        if (WINDOWS) {
            String json = output(30, "powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
                "[Console]::OutputEncoding=[Text.Encoding]::UTF8; "
                    + "ConvertTo-Json -Compress @(Get-CimInstance Win32_Process -Filter "
                    + "\\\"Name='java.exe' or Name='javaw.exe'\\\" | Select-Object ProcessId,CommandLine)");
            if (json == null || json.isBlank()) return found;
            for (Object item : Json.list(Json.parse(json.strip()))) {
                Map<String, Object> process = Json.object(item);
                String line = Json.string(process.get("CommandLine"), null);
                if (line != null) found.put(Json.number(process.get("ProcessId"), -1), line);
            }
            return found;
        }
        File[] entries = new File("/proc").listFiles((dir, name) -> name.chars().allMatch(Character::isDigit));
        if (entries == null) return found;
        for (File entry : entries) {
            try {
                Path proc = entry.toPath();
                String name = Files.readString(proc.resolve("comm")).strip();
                if (!name.equals("java")) continue;
                byte[] raw = Files.readAllBytes(proc.resolve("cmdline"));
                found.put(Long.valueOf(entry.getName()), new String(raw, StandardCharsets.UTF_8).replace('\0', ' '));
            } catch (IOException ignored) {
                // the process ended, or belongs to someone else
            }
        }
        return found;
    }

    /** Asks programs to close, then forces those that do not. */
    static void close(List<Long> pids, int graceSeconds) {
        List<ProcessHandle> handles = new ArrayList<>();
        for (long pid : pids) ProcessHandle.of(pid).ifPresent(handles::add);
        handles.forEach(ProcessHandle::destroy);
        long end = System.currentTimeMillis() + graceSeconds * 1000L;
        while (handles.stream().anyMatch(ProcessHandle::isAlive) && System.currentTimeMillis() < end) sleep(200);
        handles.stream().filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroyForcibly);
    }

    static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static boolean portFree(int port) {
        try (ServerSocket socket = new ServerSocket()) {
            socket.setReuseAddress(!WINDOWS);
            socket.bind(new InetSocketAddress(InetAddress.ofLiteral("127.0.0.1"), port));
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    static String hash(Path file, String algorithm) {
        try (var in = Files.newInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance(algorithm);
            byte[] buffer = new byte[1 << 16];
            for (int n; (n = in.read(buffer)) > 0; ) digest.update(buffer, 0, n);
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException | java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("Could not read " + file + ": " + e.getMessage(), e);
        }
    }

    /** Writes through a temporary file, so a crash never leaves half a file. */
    static void write(Path file, String text) {
        try {
            Files.createDirectories(file.getParent());
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temp, text);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new Problem("Could not write " + file + ": " + e.getMessage());
        }
    }

    static void ownerOnly(Path file) {
        if (WINDOWS) return; // files under the user profile are private already
        try {
            Files.setPosixFilePermissions(file, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
        } catch (IOException | UnsupportedOperationException ignored) {
            // some file systems have no permissions
        }
    }

    static void copyIfDifferent(Path from, Path to) {
        try {
            if (Files.isRegularFile(to) && Files.size(to) == Files.size(from)
                && hash(from, "SHA-256").equals(hash(to, "SHA-256"))) return;
            Files.createDirectories(to.getParent());
            Path temp = to.resolveSibling(to.getFileName() + ".tmp");
            Files.copy(from, temp, StandardCopyOption.REPLACE_EXISTING);
            Files.move(temp, to, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new Problem("Could not copy " + from.getFileName() + " to " + to + ": " + e.getMessage());
        }
    }

    static void copyTree(Path from, Path to) throws IOException {
        try (Stream<Path> files = Files.walk(from)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                Path target = to.resolve(from.relativize(file).toString());
                if (Files.isDirectory(file)) Files.createDirectories(target);
                else Files.copy(file, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
            }
        }
    }

    /** Deletes a folder without following links out of it. */
    static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return;
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path folder, IOException problem) throws IOException {
                if (problem != null) throw problem;
                Files.delete(folder);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
