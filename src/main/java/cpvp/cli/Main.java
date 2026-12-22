package cpvp.cli;

import cpvp.api.Engine;
import cpvp.api.InvalidInputException;
import cpvp.validate.Validator;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * {@code StockCrystal [file|-]} analyses a request; {@code StockCrystal validate [file|-]} checks the simulator against a
 * recording (damage tolerance 0.5 health, pearl tolerance 2 ticks). Exit 0 ok, 2 bad input, 1 I/O error.
 */
public final class Main {
    private static final int MAX_INPUT_BYTES = 16 * 1024 * 1024, MAX_RECORDING_BYTES = 512 * 1024 * 1024;

    public static void main(String[] args) {
        try {
            boolean validate = args.length > 0 && args[0].equals("validate");
            String file = validate ? (args.length > 1 ? args[1] : "-") : args.length == 0 ? "-" : args[0];
            InputStream in = file.equals("-") ? System.in : Files.newInputStream(Path.of(file));
            int max = validate ? MAX_RECORDING_BYTES : MAX_INPUT_BYTES;
            byte[] data = in.readNBytes(max + 1);
            if (data.length > max) throw new InvalidInputException("too_large", "", "input exceeds " + max / (1024 * 1024) + " MiB");
            String text = new String(data, StandardCharsets.UTF_8);
            if (validate) System.out.println(new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(Validator.validate(text, 0.5, 2)));
            else System.out.println(Engine.analyze(text, () -> false));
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
