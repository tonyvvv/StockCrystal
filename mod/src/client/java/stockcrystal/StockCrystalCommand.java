package stockcrystal;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import cpvp.api.InvalidInputException;
import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * /stockcrystal: runs the StockCrystal engine bundled in this mod on a saved recording, on a background thread, and
 * prints the result in chat. It only ever reads recordings, never the live game.
 */
final class StockCrystalCommand {
	private static final Logger LOG = LoggerFactory.getLogger("stockcrystal");
	private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "StockCrystal");
		t.setDaemon(true); // never keeps the game from closing
		return t;
	});
	private static final AtomicBoolean BUSY = new AtomicBoolean();

	private interface Job {
		StockCrystalBridge.Outcome run(Path recording) throws IOException, InvalidInputException;
	}

	private StockCrystalCommand() {}

	static void register(CommandDispatcher<FabricClientCommandSource> dispatcher) {
		dispatcher.register(ClientCommands.literal("stockcrystal")
				.executes(c -> usage(c.getSource()))
				.then(ClientCommands.literal("validate")
						.executes(c -> start(c.getSource(), null, StockCrystalBridge::validate))
						.then(ClientCommands.argument("file", StringArgumentType.greedyString())
								.executes(c -> start(c.getSource(), StringArgumentType.getString(c, "file"), StockCrystalBridge::validate))))
				.then(ClientCommands.literal("analyze")
						.executes(c -> usage(c.getSource()))
						.then(ClientCommands.argument("tick", IntegerArgumentType.integer(1))
								.executes(c -> analyze(c.getSource(), IntegerArgumentType.getInteger(c, "tick"), null))
								.then(ClientCommands.argument("file", StringArgumentType.greedyString())
										.executes(c -> analyze(c.getSource(), IntegerArgumentType.getInteger(c, "tick"),
												StringArgumentType.getString(c, "file")))))));
	}

	private static int usage(FabricClientCommandSource source) {
		source.sendFeedback(Component.literal("/stockcrystal validate [file]: check the engine against your most recently saved recording, or the named one"));
		source.sendFeedback(Component.literal("/stockcrystal analyze <tick> [file]: the engine's best moves at that tick of the recording"));
		return 1;
	}

	private static int analyze(FabricClientCommandSource source, int tick, String file) {
		return start(source, file, recording -> StockCrystalBridge.analyze(recording, tick, () -> false));
	}

	/** Runs {@code job} on the newest recording (or the named one) off the game thread, one job at a time. */
	private static int start(FabricClientCommandSource source, String file, Job job) {
		if (!BUSY.compareAndSet(false, true)) {
			source.sendError(Component.literal("StockCrystal is still working on the last request."));
			return 0;
		}
		source.sendFeedback(Component.literal("StockCrystal is working..."));
		Path dir = FabricLoader.getInstance().getGameDir().resolve("crystalanalysis"); // where Crystal Analysis saves recordings
		WORKER.execute(() -> {
			StockCrystalBridge.Outcome outcome;
			try {
				Path recording = file == null ? StockCrystalBridge.newestRecording(dir) : StockCrystalBridge.namedRecording(dir, file);
				outcome = recording != null ? job.run(recording) : StockCrystalBridge.Outcome.error(file == null
						? "No recordings yet. Record a fight with Crystal Analysis (/cpvprecord) first."
						: "There is no recording called " + file + " in " + dir);
			} catch (InvalidInputException e) {
				outcome = StockCrystalBridge.Outcome.error("StockCrystal could not use the recording: " + e.getMessage());
			} catch (IOException | RuntimeException | Error e) { // an Error too (such as out of memory), so chat always gets an answer
				LOG.error("StockCrystal failed", e);
				outcome = StockCrystalBridge.Outcome.error("StockCrystal failed: " + e);
			} finally {
				BUSY.set(false);
			}
			StockCrystalBridge.Outcome shown = outcome;
			source.getClient().execute(() -> {
				for (String line : shown.lines()) {
					if (shown.error()) source.sendError(Component.literal(line));
					else source.sendFeedback(Component.literal(line));
				}
			});
		});
		return 1;
	}
}
