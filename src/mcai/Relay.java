package mcai;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/** Started by the mod inside the game; passes its messages on to the background program. */
final class Relay {
    private Relay() {}

    public static void main(String[] arguments) throws IOException {
        Map<String, Object> link = Json.parseObject(Files.readString(Path.of(arguments[0])));
        try (Socket socket = new Socket(InetAddress.ofLiteral("127.0.0.1"), (int) Json.number(link.get("port"), 0))) {
            socket.setTcpNoDelay(true);
            OutputStream out = socket.getOutputStream();
            out.write((Json.write(Json.of("token", link.get("token"), "want", "ai")) + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            Thread.ofPlatform().daemon().start(() -> {
                try {
                    pass(System.in, out);
                    socket.shutdownOutput();
                } catch (IOException e) {
                    Runtime.getRuntime().halt(1);
                }
            });
            pass(socket.getInputStream(), System.out);
        }
        Runtime.getRuntime().halt(0);
    }

    private static void pass(InputStream from, OutputStream to) throws IOException {
        byte[] buffer = new byte[1 << 14];
        for (int n; (n = from.read(buffer)) >= 0; ) {
            to.write(buffer, 0, n);
            to.flush();
        }
    }
}
