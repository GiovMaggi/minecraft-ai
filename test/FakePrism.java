package mcai;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Stands in for Prism Launcher: starts the stand-in game the way Prism starts Minecraft. */
public final class FakePrism {
    private FakePrism() {}

    public static void main(String[] arguments) throws Exception {
        List<String> given = List.of(arguments);
        String instance = given.get(given.indexOf("--launch") + 1);
        String account = given.get(given.indexOf("--profile") + 1);
        String server = given.contains("--server") ? given.get(given.indexOf("--server") + 1) : "";
        Path data = Path.of(given.get(given.indexOf("--dir") + 1));
        Prism prism = new Prism(data, List.of(), false);
        Path instances = prism.instancesFolder();
        Path folder = prism.compatibleInstances(instances).stream().filter(option -> option.launchId().equals(instance))
            .map(Prism.PlayerInstance::folder).findFirst().orElseGet(() -> instances.resolve(instance));
        Path settings = folder.resolve("instance.cfg");
        String text = Files.readString(settings).replaceAll("(?m)^lastLaunchTime=.*\\R?", "");
        Files.writeString(settings, text + "lastLaunchTime=" + System.currentTimeMillis() + "\n");
        Path game = Files.createDirectories(folder.resolve("minecraft"));
        List<String> command = new ArrayList<>(List.of(System.getenv("FAKE_JAVA"), "-Dfile.encoding=UTF-8",
            "-Djava.library.path=" + folder.toString().replace('\\', '/') + "/natives", "-cp", System.getenv("FAKE_CLASSES"),
            "mcai.FakeGame", folder.toString(), account, server));
        Path log = Path.of(System.getenv("FAKE_OUT")).resolve("game-" + account + ".log");
        new ProcessBuilder(command).directory(game.toFile()).redirectInput(Os.nullDevice()).redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile())).start();
    }
}
