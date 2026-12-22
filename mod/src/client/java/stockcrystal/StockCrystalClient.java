package stockcrystal;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;

/** /stockcrystal runs the StockCrystal engine on fight recordings saved by the Crystal Analysis mod. */
public final class StockCrystalClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) -> StockCrystalCommand.register(dispatcher));
	}
}
