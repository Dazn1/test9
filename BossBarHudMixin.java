package com.example.runecooldown.mixin;

import com.example.runecooldown.RuneCooldownClient;
import com.example.runecooldown.RuneConfig;
import net.minecraft.client.gui.hud.BossBarHud;
import net.minecraft.client.util.math.MatrixStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(BossBarHud.class)
public class BossBarHudMixin {
	@Inject(method = "render", at = @At("HEAD"), cancellable = true)
	private void runecooldown$hideVanilla(MatrixStack matrices, CallbackInfo ci) {
		RuneConfig cfg = RuneCooldownClient.config();
		if (cfg != null && cfg.hideVanillaBossBars) {
			ci.cancel();
		}
	}
}
