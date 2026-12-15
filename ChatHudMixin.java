package com.example.runecooldown.mixin;

import com.example.runecooldown.AbilityTracker;
import net.minecraft.client.gui.hud.ChatHud;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Legge i messaggi in chat per accorgersi quando usi un'abilita' ("... You used your dash!").
 * require = 0: se in futuro il metodo cambia, la mod continua a funzionare (senza questa funzione).
 */
@Mixin(ChatHud.class)
public class ChatHudMixin {
	@Inject(method = "addMessage(Lnet/minecraft/text/Text;)V", at = @At("HEAD"), require = 0)
	private void runecooldown$onMessage(Text message, CallbackInfo ci) {
		try {
			AbilityTracker.onChat(message.getString());
		} catch (Throwable ignored) {
			// mai rompere la chat
		}
	}
}
