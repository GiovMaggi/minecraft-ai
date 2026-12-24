package mcai;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Stands in for the AI program: checks how it is called and answers with fixed moves. */
public final class FakeAi {
    private FakeAi() {}

    public static void main(String[] arguments) throws Exception {
        List<String> given = List.of(arguments);
        if (given.contains("status")) {
            System.out.println(Json.write(Json.of("loggedIn", !"1".equals(System.getenv("FAKE_SIGNED_OUT")),
                "authMethod", "claude.ai", "apiProvider", "firstParty", "subscriptionType", "pro")));
            return;
        }
        String instructions = Files.readString(Path.of(given.get(given.indexOf("--system-prompt-file") + 1)));
        Map<String, Object> seen = Json.of("arguments", given, "instructions", instructions, "key", System.getenv("ANTHROPIC_API_KEY"));
        Os.write(Path.of(System.getenv("FAKE_OUT")).resolve("ai.json"), Json.write(seen));
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        int count = 0;
        for (String line; (line = in.readLine()) != null; count++) {
            String text = Json.string(Json.object(Json.parseObject(line).get("message")).get("content"), "");
            String answer = text.contains("STEP OUT") && count > 0 ? "I would rather not." : "CHECK \u00e9 me@example.org -> 12\n!wait()";
            System.out.println("a warning that is not JSON");
            System.out.println(Json.write(Json.of("type", "result", "is_error", text.contains("FAIL"), "result", answer,
                "usage", Json.of("input_tokens", 5, "output_tokens", 7))));
            System.out.flush();
        }
    }
}
