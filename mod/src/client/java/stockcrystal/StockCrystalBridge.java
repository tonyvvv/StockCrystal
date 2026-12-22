package stockcrystal;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import cpvp.api.Engine;
import cpvp.api.InvalidInputException;
import cpvp.validate.Validator;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Runs the StockCrystal engine bundled in this mod on recordings saved by the Crystal Analysis mod. It does the same two jobs
 * as StockCrystal's command line (validating a recording, and analysing one position) and returns a few lines for chat;
 * the full JSON result is saved next to the recording. No Minecraft classes here, so it also runs outside the game.
 */
final class StockCrystalBridge {
	/** The command line's tolerances: 0.5 health for blast damage, 2 ticks for pearl flights. */
	static final double DAMAGE_TOLERANCE = 0.5;
	static final int PEARL_TOLERANCE_TICKS = 2;
	private static final long MAX_RECORDING_BYTES = 512L * 1024 * 1024; // the command line's limit for recordings
	private static final Pattern RECORDING_NAME = Pattern.compile("recording-\\d{8}-\\d{6}\\.json");
	private static final int SHOWN_CANDIDATES = 3;
	/** Memory per byte of recording, with margin over what real fights needed: analyze 19-23x, validate 26-32x (near spawn). */
	private static final int ANALYZE_MEMORY = 25, VALIDATE_MEMORY = 35;

	/** Lines to show in chat; {@code error} lines are shown as errors. */
	record Outcome(List<String> lines, boolean error) {
		static Outcome error(String line) {
			return new Outcome(List.of(line), true);
		}
	}

	private StockCrystalBridge() {}

	/** The last saved recording in {@code dir}, or null if there is none. Not by name: names go back an hour when clocks do. */
	static Path newestRecording(Path dir) throws IOException {
		if (!Files.isDirectory(dir)) return null;
		try (Stream<Path> files = Files.list(dir)) {
			return files.filter(p -> RECORDING_NAME.matcher(p.getFileName().toString()).matches() && Files.isRegularFile(p))
					.max(Comparator.comparingLong((Path p) -> p.toFile().lastModified()).thenComparing(p -> p.getFileName().toString()))
					.orElse(null);
		}
	}

	/** A file in {@code dir} by name, ".json" optional; null if there is no such file in that folder. */
	static Path namedRecording(Path dir, String name) {
		try {
			Path base = dir.toAbsolutePath().normalize();
			Path p = base.resolve(name.toLowerCase(Locale.ROOT).endsWith(".json") ? name : name + ".json").normalize();
			return p.startsWith(base) && Files.isRegularFile(p) ? p : null;
		} catch (InvalidPathException e) {
			return null;
		}
	}

	/** Compares the engine with the recording, like "StockCrystal validate". The full report goes to *-validation.json. */
	static Outcome validate(Path recording) throws IOException, InvalidInputException {
		JsonObject report = Validator.validate(read(recording, VALIDATE_MEMORY), DAMAGE_TOLERANCE, PEARL_TOLERANCE_TICKS);
		Path saved = sibling(recording, "-validation.json");
		Files.writeString(saved, new GsonBuilder().setPrettyPrinting().create().toJson(report), StandardCharsets.UTF_8);

		JsonObject checks = report.getAsJsonObject("checks");
		List<String> lines = new ArrayList<>();
		lines.add("StockCrystal checked " + recording.getFileName() + " (" + report.get("frames").getAsInt() + " frames, "
				+ report.get("events").getAsInt() + " events):");
		// Both checks count each explosion once per player in the frame, reached or not (damage skips players who popped or died).
		lines.add(check(checks.getAsJsonObject("damage"), "Blast damage (per player, per explosion)", "off by more than " + DAMAGE_TOLERANCE + " health", "%.2f health"));
		lines.add(check(checks.getAsJsonObject("totem_pop"), "Totem pops (per player, per explosion)", "predicted wrongly", null));
		lines.add(check(checks.getAsJsonObject("pearl_flight"), "Pearl flights", "off by more than " + PEARL_TOLERANCE_TICKS + " ticks", "%.0f ticks"));
		int skipped = report.get("skippedCount").getAsInt();
		if (skipped > 0) lines.add(skipped + " events could not be checked; the report says why.");
		lines.add("Full report: " + saved);
		return new Outcome(lines, false);
	}

	/**
	 * The engine's best moves for the recording player (the first player in every frame) at {@code tick}, as if that frame
	 * were sent to StockCrystal with its default search limits. The full result goes to *-tick&lt;N&gt;.json.
	 */
	static Outcome analyze(Path recording, int tick, BooleanSupplier cancel) throws IOException, InvalidInputException {
		JsonObject root;
		try {
			root = JsonParser.parseString(read(recording, ANALYZE_MEMORY)).getAsJsonObject();
		} catch (RuntimeException e) {
			if (e.getCause() instanceof OutOfMemoryError oom) throw oom; // Gson wraps running out of memory as a parse error
			throw new InvalidInputException("malformed_json", "", "the recording is not a JSON object: " + e.getMessage());
		}
		if (!root.has("frames") || !root.get("frames").isJsonArray())
			throw new InvalidInputException("missing_field", "$", "a recording needs a 'frames' array");

		// A frame without "blocks" keeps the blocks of the frames before it (RECORDING.md), as the validator reads it.
		JsonArray frames = root.getAsJsonArray("frames");
		JsonObject frame = null;
		JsonElement blocks = null;
		int first = 0, last = 0;
		for (int i = 0; i < frames.size() && frame == null; i++) {
			JsonElement t = frames.get(i).isJsonObject() ? frames.get(i).getAsJsonObject().get("tick") : null;
			if (t == null || !t.isJsonPrimitive() || !t.getAsJsonPrimitive().isNumber())
				throw new InvalidInputException("invalid_value", "$.frames[" + i + "]", "each frame must be an object with a whole-number tick");
			JsonObject f = frames.get(i).getAsJsonObject();
			if (f.has("blocks")) blocks = f.get("blocks");
			if (i == 0) first = t.getAsInt();
			last = t.getAsInt();
			if (last == tick) {
				frame = f.deepCopy();
				if (!frame.has("blocks") && blocks != null) frame.add("blocks", blocks.deepCopy());
			}
		}
		if (frame == null)
			return Outcome.error(frames.isEmpty() ? recording.getFileName() + " has no frames."
					: "No frame at tick " + tick + " in " + recording.getFileName() + ". Its frames run from tick " + first + " to " + last
					+ ", with gaps while nobody was in range or a player was dead.");

		JsonElement players = frame.get("players");
		if (players == null || !players.isJsonArray() || players.getAsJsonArray().isEmpty() || !players.getAsJsonArray().get(0).isJsonObject()
				|| !players.getAsJsonArray().get(0).getAsJsonObject().has("id"))
			throw new InvalidInputException("missing_field", "tick " + tick, "the frame has no players");
		JsonObject request = new JsonObject();
		request.addProperty("apiVersion", Engine.API_VERSION);
		request.add("perspective", players.getAsJsonArray().get(0).getAsJsonObject().get("id"));
		if (root.has("options")) request.add("options", root.get("options"));
		request.add("state", frame);
		String resultJson = Engine.analyze(request.toString(), cancel);
		Path saved = sibling(recording, "-tick" + tick + ".json");
		Files.writeString(saved, resultJson, StandardCharsets.UTF_8);

		JsonObject result = JsonParser.parseString(resultJson).getAsJsonObject();
		JsonObject stats = result.getAsJsonObject("stats"), uncertainty = result.getAsJsonObject("uncertainty");
		List<String> lines = new ArrayList<>();
		lines.add(String.format(Locale.ROOT, "StockCrystal at tick %d of %s, for %s (depth %d, %,d positions, %.1f s):",
				tick, recording.getFileName(), result.get("perspective").getAsString(), stats.get("depthReached").getAsInt(),
				stats.get("nodes").getAsLong(), stats.get("elapsedMs").getAsLong() / 1000.0));
		JsonArray candidates = result.getAsJsonArray("candidates");
		for (int i = 0; i < Math.min(SHOWN_CANDIDATES, candidates.size()); i++) {
			JsonObject c = candidates.get(i).getAsJsonObject();
			lines.add("  " + (i + 1) + ". " + describe(c.getAsJsonObject("action")) + "   " + score(c.get("score")));
		}
		if (!uncertainty.get("searchComplete").getAsBoolean()) {
			String stoppedBy = stats.get("stoppedBy").getAsString();
			lines.add("The search stopped early (" + (stoppedBy.equals("TIME") ? "time limit" : stoppedBy.equals("NODES") ? "position limit" : "cancelled")
					+ "), so a deeper search could change this.");
		}
		if (!uncertainty.getAsJsonArray("assumedFields").isEmpty())
			lines.add("Some values could not be seen (such as the opponent's inventory) and were assumed; the full result lists them.");
		lines.add("Full result: " + saved);
		return new Outcome(lines, false);
	}

	private static String check(JsonObject stat, String label, String mismatch, String worstFormat) {
		int checked = stat.get("checked").getAsInt(), bad = stat.get("mismatches").getAsInt();
		if (checked == 0) return label + ": nothing to check";
		String line = label + ": " + checked + " checked, " + bad + " " + mismatch;
		if (bad > 0 && worstFormat != null) line += " (worst " + String.format(Locale.ROOT, worstFormat, stat.get("maxAbsError").getAsDouble()) + ")";
		return line;
	}

	private static String describe(JsonObject action) {
		String type = action.get("type").getAsString();
		StringBuilder s = new StringBuilder(type.replace('_', ' '));
		JsonElement pos = action.get("pos");
		if (pos != null && pos.isJsonArray()) {
			JsonArray p = pos.getAsJsonArray();
			s.append(type.equals("move") || type.equals("throw_pearl") ? " to " : " at ")
					.append(p.get(0).getAsInt()).append(' ').append(p.get(1).getAsInt()).append(' ').append(p.get(2).getAsInt());
		}
		return s.toString();
	}

	/** Scores are rough health points for the analysed player; about +-10000 means a forced kill or death within the search. */
	private static String score(JsonElement score) {
		if (score == null || score.isJsonNull()) return "(not scored)";
		double v = score.getAsDouble();
		if (v >= 5000) return "(forced kill)";
		if (v <= -5000) return "(forced death)";
		return String.format(Locale.ROOT, "%+.2f", v);
	}

	/** {@code factor} is the memory the job needs per byte of recording (ANALYZE_MEMORY, VALIDATE_MEMORY). */
	private static String read(Path file, int factor) throws IOException, InvalidInputException {
		long size = Files.size(file);
		if (size > MAX_RECORDING_BYTES)
			throw new InvalidInputException("too_large", "", "the recording is larger than " + MAX_RECORDING_BYTES / (1024 * 1024) + " MiB");
		// Running out of memory here would hit the game too. shortcut: factors measured on real fights, stream the file if real fights get refused.
		Runtime rt = Runtime.getRuntime();
		long free = rt.maxMemory() - (rt.totalMemory() - rt.freeMemory());
		if (size * factor > free) { // much of what looks used can be garbage not collected yet (the last job's, a stopped recording's)
			System.gc();
			free = rt.maxMemory() - (rt.totalMemory() - rt.freeMemory());
		}
		if (size * factor > free)
			throw new InvalidInputException("too_large", "", String.format(Locale.ROOT, "this %.1f MiB recording needs about %d MiB of memory and the game has %d MiB free;"
					+ " give Minecraft more memory or use StockCrystal's command line", size / 1048576.0, size * factor >> 20, free >> 20));
		return Files.readString(file, StandardCharsets.UTF_8);
	}

	/** recording-X.json becomes recording-X&lt;suffix&gt; in the same folder. */
	private static Path sibling(Path recording, String suffix) {
		String name = recording.getFileName().toString();
		return recording.resolveSibling((name.toLowerCase(Locale.ROOT).endsWith(".json") ? name.substring(0, name.length() - 5) : name) + suffix);
	}
}
