package com.example.runecooldown;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class RuneCooldownClient implements ClientModInitializer {
	public static final String MOD_ID = "runecooldown";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	private static RuneConfig config;
	private static KeyBinding openSettingsKey;

	public static RuneConfig config() {
		return config;
	}

	@Override
	public void onInitializeClient() {
		config = RuneConfig.load();
		AbilityDb.load();
		AbilityTracker.loadBound();

		openSettingsKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
				"key.runecooldown.settings",
				InputUtil.Type.KEYSYM,
				GLFW.GLFW_KEY_K,
				"category.runecooldown"
		));

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			AbilityTracker.tick(client);
			while (openSettingsKey.wasPressed()) {
				if (client.currentScreen == null) {
					client.setScreen(new SettingsScreen(null));
				}
			}
		});

		HudRenderCallback.EVENT.register(RuneHud::render);
		LOGGER.info("Rune Cooldown HUD loaded. Press K in game for the settings.");
	}
}
