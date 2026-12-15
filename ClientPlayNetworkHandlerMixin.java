package com.example.runecooldown.mixin;

import com.example.runecooldown.AbilityTracker;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.MessageType;
import net.minecraft.network.packet.s2c.play.GameMessageS2CPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Reads every message the server sends (chat, system and action bar) before any client mod can change it,
 * so we notice when you use an ability even if the message is not shown in the chat.
 * require = 0: if the method changes, the mod keeps working without this feature.
 */
@Mixin(ClientPlayNetworkHandler.class)
public class ClientPlayNetworkHandlerMixin {
	@Inject(method = "onGameMessage", at = @At("HEAD"), require = 0)
	private void runecooldown$onGameMessage(GameMessageS2CPacket packet, CallbackInfo ci) {
		try {
			// the handler first runs on the network thread, then again on the game thread: use only the second one
			if (!MinecraftClient.getInstance().isOnThread()) {
				return;
			}
			AbilityTracker.onPacketMessage(packet.getMessage().getString(), packet.getType() != MessageType.CHAT);
		} catch (Throwable ignored) {
			// never break the chat
		}
	}
}
