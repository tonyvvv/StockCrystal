package cpvp.cli;

import cpvp.api.Engine;
import cpvp.api.InvalidInputException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Reads a request (file argument, or stdin when absent or "-"), prints the analysis. Exit 0 ok, 2 bad input, 1 I/O error. */
public final class Main {
    private static final int MAX_INPUT_BYTES = 16 * 1024 * 1024;

    public static void main(String[] args) {
        try {
            InputStream in = args.length == 0 || args[0].equals("-") ? System.in : Files.newInputStream(Path.of(args[0]));
            byte[] data = in.readNBytes(MAX_INPUT_BYTES + 1);
            if (data.length > MAX_INPUT_BYTES) throw new InvalidInputException("too_large", "", "request exceeds 16 MiB");
            System.out.println(Engine.analyze(new String(data, StandardCharsets.UTF_8), () -> false));
        } catch (InvalidInputException e) {
            com.google.gson.JsonObject err = new com.google.gson.JsonObject(), body = new com.google.gson.JsonObject();
            body.addProperty("code", e.code);
            body.addProperty("path", e.path);
            body.addProperty("message", e.getMessage());
            err.add("error", body);
            System.out.println(err);
            System.exit(2);
        } catch (IOException e) {
            System.err.println("cannot read request: " + e.getMessage());
            System.exit(1);
        }
    }
}
