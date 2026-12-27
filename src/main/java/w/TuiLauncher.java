package w;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Launch the bundled client locally, without loading Node into the attached JVM. */
final class TuiLauncher {
    private TuiLauncher() {
    }

    static void checkNode() throws InterruptedException {
        try {
            Process check = new ProcessBuilder("node", "-e",
                    "process.exit(Number(process.versions.node.split('.')[0]) >= 22 ? 0 : 1)")
                    .inheritIO().start();
            if (check.waitFor() == 0) {
                return;
            }
        } catch (IOException ignored) {
            // Present the same installation hint for a missing or inaccessible executable.
        }
        System.err.println("The terminal client requires Node.js 22+ on PATH. The Web UI works without Node.js.");
        System.exit(1);
    }

    static int run(String[] args) throws IOException, InterruptedException {
        Path directory = Files.createTempDirectory("swapper-tui-");
        Path script = directory.resolve("swapper.mjs");
        directory.toFile().deleteOnExit();
        script.toFile().deleteOnExit();
        try {
            try (InputStream resource = TuiLauncher.class.getResourceAsStream("/tui/swapper.mjs")) {
                if (resource == null) {
                    throw new IOException("Missing tui/swapper.mjs. Rebuild with Maven or use a released swapper.jar.");
                }
                Files.copy(resource, script);
            }
            List<String> command = new ArrayList<>(Arrays.asList("node", script.toString()));
            if (args.length == 0) {
                command.add("http://127.0.0.1:" + System.getProperty("w_http_port", "8000"));
            } else {
                command.addAll(Arrays.asList(args));
            }
            Process client = new ProcessBuilder(command).inheritIO().start();
            try {
                return client.waitFor();
            } finally {
                client.destroy();
            }
        } finally {
            Files.deleteIfExists(script);
            Files.deleteIfExists(directory);
        }
    }
}
