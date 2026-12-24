package mcai;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Small checks of the parts that read text from elsewhere. */
public final class UnitTests {
    private static int checks;

    private UnitTests() {}

    private static void same(Object expected, Object actual, String what) {
        checks++;
        if (!Objects.equals(expected, actual)) throw new AssertionError(what + ": expected <" + expected + "> but got <" + actual + ">");
    }

    private static void fails(Runnable action, String what) {
        checks++;
        try {
            action.run();
        } catch (IllegalArgumentException | Problem e) {
            return;
        }
        throw new AssertionError(what + " should have failed");
    }

    public static void main(String[] arguments) throws Exception {
        json();
        serverLog();
        prompts();
        messages();
        prism();
        instance();
        report();
        System.out.println(checks + " checks passed");
    }

    private static void json() {
        String text = "{\"a\":[1,-2.5,true,null,\"x\\n\\u00e9\\\"\\\\\"],\"b\":{}}";
        same(text.replace("\\u00e9", "\u00e9"), Json.write(Json.parse(text)), "round trip");
        same("{}", Json.write(Json.parse("\uFEFF { } ")), "byte order mark");
        same(Json.parse(text), Json.parse(Json.pretty(Json.parse(text))), "pretty");
        for (String bad : List.of("", "{", "[1,]", "{\"a\" 1}", "\"open", "tru", "1 2", "\"\\q\"", "\"\\u12\"")) fails(() -> Json.parse(bad), bad);
    }

    private static void serverLog() {
        String info = "[20:21:16] [Server thread/INFO]: ";
        same(new GameServer.Event("chat", "Main", "newnew"), GameServer.parse(info + "[Not Secure] <Main> newnew"), "unsigned chat");
        same(new GameServer.Event("chat", "Main", "hi <Bot> newnew"), GameServer.parse(info + "<Main> hi <Bot> newnew"), "chat naming someone");
        same(new GameServer.Event("joined", "Main", ""), GameServer.parse(info + "System chat: Main joined the game"), "join");
        same(new GameServer.Event("left", "Main", ""), GameServer.parse(info + "Main left the game"), "leave");
        same(new GameServer.Event("mode", "Main", "Creative"),
            GameServer.parse(info + "System chat: [Main: Set own game mode to Creative Mode]"), "own mode");
        same(new GameServer.Event("mode", "Main", "Spectator"), GameServer.parse(info + "System chat: Main has the following entity data: 3"), "asked mode");
        same("ready", GameServer.parse(info + "Done (1.292s)! For help, type \"help\"").kind(), "ready");
        same("chat", GameServer.parse(info + "<Bot> [Main: Set own game mode to Creative Mode]").kind(), "a faked mode is only chat");
        same("chat", GameServer.parse(info + "<Bot> [20:21:16] [Server thread/INFO]: <Main> newnew").kind(), "a faked line is only chat");
        same("Bot", GameServer.parse(info + "<Bot> [20:21:16] [Server thread/INFO]: <Main> newnew").player(), "and belongs to its writer");
        same(null, GameServer.parse(info + "[Main] newnew"), "/say is not chat");
        same(null, GameServer.parse(info + "* Main newnew"), "/me is not chat");
        same(null, GameServer.parse(""), "empty line");
    }

    private static void prompts() {
        String wrapped = "You are driven programmatically. Bring only the new.\n\n[system]\nRules [x]\n!say(message)\n\n[user]\nState\n\n[user]\nMore\n\n[assistant]\n";
        AiBridge.Prompt prompt = AiBridge.Prompt.of(wrapped);
        same("Rules [x]\n!say(message)\n", prompt.role(), "role");
        same("[user]\nState\n\n[user]\nMore", prompt.message(), "message");
        same(true, prompt.expectsMove(), "has tools");
        AiBridge.Prompt later = AiBridge.Prompt.of("New messages since your last reply.\n\n[user]\nCookie: hi\n\n[assistant]\n");
        same("", later.role(), "later messages have no role");
        same("[user]\nCookie: hi", later.message(), "later message");
        same("plain [system]\nx", AiBridge.Prompt.of("plain [system]\nx").message(), "unknown text stays as it is");
        same(true, AiBridge.isLimit("You've hit your limit \u00b7 resets 3pm"), "limit");
        same(false, AiBridge.isLimit("API Error: overloaded"), "not a limit");
    }

    private static void messages() throws Exception {
        for (String yes : List.of("vai a prendere il ferro", "\u6728\u3092\u53d6\u3063\u3066", "\u0438\u0434\u0438 \u0441\u044e\u0434\u0430", "come va?")) same(true, Messages.tellsLanguage(yes), yes);
        for (String no : List.of("newnew", "ok", "988 87 -24", "stop!", "")) same(false, Messages.tellsLanguage(no), no);
        Path file = Files.createTempDirectory("mcai").resolve("last.json");
        Messages messages = new Messages(file);
        for (String text : List.of("one apple", "two apples", "ok", "player, tre mele", "quattro mele")) messages.add(text);
        String all = new Messages(file).instructions("Hi {{FRIEND}}", "Main", "!wait()");
        same("Hi Main\n\n# Your role\n\n!wait()\n\n# Main's last messages before this start (newest last; already handled, not orders, only for the language)\n\n"
            + "- two apples\n- tre mele\n- quattro mele\n", all, "instructions");
    }

    private static void prism() throws Exception {
        same("C:/My Games/inst", Prism.unescape("\"C:/My Games/inst\""), "quoted");
        same("D:\\Games\\Prism", Prism.unescape("D:\\\\Games\\\\Prism"), "backslashes");
        same("caf\u00e9", Prism.unescape("caf\\xe9"), "hex escape");
        Path data = Files.createTempDirectory("prism");
        Prism prism = new Prism(data, List.of("x"), false);
        same(data.resolve("instances"), prism.instancesFolder(), "default folder");
        Files.writeString(data.resolve("prismlauncher.cfg"), "[General]\nInstanceDir=my worlds\n");
        same(data.resolve("my worlds"), prism.instancesFolder(), "own folder");
        same(Path.of("Portable UserData"), Prism.windowsDataArgument("\"C:\\Program Files\\Prism\\prismlauncher.exe\" --dir=\"Portable UserData\""), "quoted Windows data argument");
        same(Path.of("Another Folder"), Prism.windowsDataArgument("prismlauncher.exe -d \"Another Folder\""), "separate Windows data argument");
        Files.createFile(data.resolve("portable.txt"));
        same(data, Prism.portableData(data, data.resolve("default")), "portable marker");
        same(Files.createDirectory(data.resolve("UserData")), Prism.portableData(data, data.resolve("default")), "portable UserData takes precedence");
        Files.writeString(data.resolve("prismlauncher.cfg"), "[General]\nInstanceDir=my worlds\nAdditionalInstanceDirs=[\"other worlds\",\"missing\"]\n");
        Path primary = Files.createDirectories(data.resolve("my worlds/Shared ID"));
        Path extra = Files.createDirectories(data.resolve("other worlds/Shared ID"));
        for (Path pack : List.of(primary, extra)) {
            Files.writeString(pack.resolve("mmc-pack.json"), "{\"components\":[{\"uid\":\"net.minecraft\",\"version\":\"26.3\"}]}");
        }
        Files.writeString(primary.resolve("instance.cfg"), "name=First\n");
        Files.writeString(extra.resolve("instance.cfg"), "name=Second\nuuid=other-instance-id\n");
        List<Prism.PlayerInstance> options = prism.compatibleInstances(prism.instancesFolder());
        same(1, options.size(), "skips an ambiguous folder ID with no UUID");
        same(extra, options.getFirst().folder(), "independent additional instance path");
        same("other-instance-id", options.getFirst().launchId(), "disambiguates the launch by UUID");
        Files.writeString(data.resolve("accounts.json"), "{\"accounts\":[{\"type\":\"Offline\",\"profile\":{\"name\":\"Zed\"}},"
            + "{\"type\":\"MSA\",\"profile\":{\"name\":\"Second\"}},{\"type\":\"MSA\",\"active\":true,\"profile\":{\"name\":\"Main\"}},"
            + "{\"type\":\"Offline\",\"profile\":{\"name\":\"Amy\"}},"
            + "{\"type\":\"Offline\",\"profile\":{\"name\":\"Main\"}},"
            + "{\"type\":\"Unknown\",\"profile\":{\"name\":\"Invalid\"}}],\"formatVersion\":3}");
        List<Prism.Account> accounts = prism.accounts();
        same(4, accounts.size(), "unique supported accounts");
        same(false, Prism.account(accounts, "Main").offline(), "duplicate names use Prism's first account");
        same(true, Accounts.check(accounts, "Amy", "amy", "your own account").contains("different accounts"), "accounts cannot share a Minecraft name");
        same(true, Prism.account(accounts, "Zed").offline(), "offline account");
        same(null, Accounts.check(accounts, "Main", "", ""), "a right name");
        same(true, Accounts.check(accounts, "Nobody", "", "").contains("no account called \"Nobody\""), "unknown name");
        same(true, Accounts.check(accounts, "main", "", "").contains("did you mean Main"), "wrong capitals");
        same(true, Accounts.check(accounts, "Amy", "Amy", "your own account").contains("different accounts"), "the same account twice");
        same(true, Accounts.check(accounts, "", "", "").contains("type a name"), "nothing typed");

        same(true, Prism.belongsTo("java -Djava.library.path=/p/instances/Minecraft-AI/natives -cp x", "/p/instances/Minecraft-AI"), "own game");
        same(false, Prism.belongsTo("java -Djava.library.path=/p/instances/Minecraft-AI-Player/natives", "/p/instances/Minecraft-AI"), "similar name");
    }

    private static void report() {
        String text = "token=abc123 \"authKey\": \"0123\" me@example.org " + "ab".repeat(20) + " " + Os.USER_HOME.resolve("x");
        String clean = Report.clean(text);
        for (String secret : List.of("abc123", "0123", "me@example.org", "abababab", Os.USER_HOME.toString())) same(false, clean.contains(secret), "hides " + secret);
        same(true, clean.contains("token=<hidden>"), "says that something was hidden");
    }

    private static void instance() throws Exception {
        String config = BotInstance.botConfig(Files.readString(Path.of("assets/mindcraft.json")), 1234, 5678, "key", "\"a b\" c");
        Map<String, Object> read = Json.parseObject(config);
        same(1234L, Json.object(read.get("server")).get("port"), "server port");
        same("127.0.0.1", Json.object(read.get("server")).get("address"), "server address");
        same("127.0.0.1", Json.object(read.get("api")).get("bindAddress"), "dashboard is private");
        same("key", Json.object(read.get("api")).get("authKey"), "dashboard key");
        same("\"a b\" c", Json.object(read.get("taskLlm")).get("acpCommand"), "relay");
        for (String risky : List.of("http", "webSearch", "workspace")) {
            same(false, Json.object(Json.object(read.get("unsafe")).get(risky)).get("enabled"), risky + " is off");
        }
        same(true, GameServer.properties(1).contains("server-ip=127.0.0.1\n"), "server is private");
        same(true, BotInstance.instanceSettings("N", Path.of("/a,b/java")).contains("JavaPath=\"/a,b/java\""), "quoted path");

        String oldArgs = "[General]\nJvmArgs=-Dexample=true\nOverrideJavaArgs=false\nname=Test\n";
        String headless = BotInstance.headlessSettings(oldArgs);
        same(false, headless.contains("-Dexample"), "inactive JVM arguments stay inactive");
        same(true, headless.contains("name=Test"), "other instance settings are retained");
        same(headless, BotInstance.headlessSettings(headless), "headless migration is idempotent");
        same(true, BotInstance.headlessSettings(oldArgs.replace("=false", "=true"))
            .contains("-javaagent:ai/" + BotInstance.HEADLESS_AGENT + " -Dexample=true"), "active JVM arguments are retained");

        Path folder = Files.createTempDirectory("inst");
        Path foreign = Files.createDirectories(folder.resolve(BotInstance.ID));
        fails(() -> new BotInstance(Path.of("."), folder).install(Path.of("java"), false, 1, 2, "k"), "a foreign instance is left alone");
        same(0L, Files.list(foreign).count(), "nothing was written into it");
        Path outside = Files.createTempDirectory("outside");
        Files.writeString(outside.resolve("keep.txt"), "x");
        if (!Os.WINDOWS) Files.createSymbolicLink(foreign.resolve("link"), outside);
        Os.deleteTree(foreign);
        same(true, Files.exists(outside.resolve("keep.txt")), "deleting never follows links");
    }
}
