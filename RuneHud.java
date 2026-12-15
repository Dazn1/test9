package com.example.runecooldown;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawableHelper;
import net.minecraft.client.util.math.MatrixStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Disegna il pannello verticale con le abilita'.
 */
public final class RuneHud {

	public static final class Row {
		public final String text;
		public final int color;
		/** Stato reale dell'abilita', oppure null se e' una riga di anteprima. */
		public final AbilityTracker.State state;

		Row(String text, int color, AbilityTracker.State state) {
			this.text = text;
			this.color = color;
			this.state = state;
		}
	}

	/** Rettangolo del pannello sullo schermo (gia' scalato), aggiornato a ogni disegno. */
	public static float boundsX;
	public static float boundsY;
	public static float boundsW;
	public static float boundsH;

	/** Righe disegnate l'ultima volta (serve alla schermata impostazioni). */
	public static List<Row> lastRows = new ArrayList<>();

	private RuneHud() {
	}

	public static String formatTime(double seconds, RuneConfig cfg) {
		long s = (long) Math.ceil(seconds);
		if (cfg.minutesFrom > 0 && s >= cfg.minutesFrom) {
			return (s / 60) + ":" + String.format(Locale.ROOT, "%02d", s % 60);
		}
		return s + "s";
	}

	/** Warm-up times are short, so show one decimal (7.5s). */
	public static String formatWarmup(double seconds) {
		return String.format(Locale.ROOT, "%.1fs", Math.max(0, seconds));
	}

	public static List<Row> buildRows(RuneConfig cfg, boolean preview) {
		List<Row> rows = new ArrayList<>();
		// rows of abilities you cannot use right now (white): shown after all the others
		List<Row> inactiveRows = new ArrayList<>();
		for (AbilityTracker.State s : AbilityTracker.states()) {
			// abilities that are not in your /binds are not shown at all
			if (cfg.onlyBound && !AbilityTracker.isBound(s.def)) {
				continue;
			}
			Row row;
			boolean inactive = cfg.dimInactive && !AbilityTracker.isActive(s.def);
			boolean warmShown = s.warming && (!s.active || s.warmRemaining >= s.remaining);
			if (warmShown) {
				String text = cfg.warmupFormat
						.replace("{name}", s.def.name)
						.replace("{time}", formatWarmup(s.warmRemaining));
				row = new Row(text, rowColor(cfg, s, cooldownColor(cfg, s.def)), s);
			} else if (s.active) {
				String time = s.remaining >= 0
						? formatTime(s.remaining, cfg)
						: Math.round(s.percent * 100) + "%";
				String text = cfg.cooldownFormat
						.replace("{name}", s.def.name)
						.replace("{time}", time);
				row = new Row(text, rowColor(cfg, s, cooldownColor(cfg, s.def)), s);
			} else {
				String fmt = inactive ? cfg.inactiveFormat : cfg.readyFormat; // no "ready" on things you cannot use now
				row = new Row(fmt.replace("{name}", s.def.name),
						rowColor(cfg, s, readyColor(cfg, s.def)), s);
			}
			(cfg.inactiveLast && inactive ? inactiveRows : rows).add(row);
		}
		rows.addAll(inactiveRows);
		while (rows.size() > cfg.maxRows) {
			rows.remove(rows.size() - 1);
		}
		if (rows.isEmpty() && preview) {
			rows.add(new Row(cfg.readyFormat.replace("{name}", "Sneeze"), readyColor(cfg, AbilityDb.find("Sneeze")), null));
			rows.add(new Row(cfg.cooldownFormat.replace("{name}", "High on Love").replace("{time}", "112s"),
					cooldownColor(cfg, AbilityDb.find("High on Love")), null));
			rows.add(new Row(cfg.warmupFormat.replace("{name}", "Hover Sequence").replace("{time}", "5.0s"),
					cooldownColor(cfg, AbilityDb.find("Hover Sequence")), null));
			rows.add(new Row(cfg.readyFormat.replace("{name}", "Lunge"), readyColor(cfg, AbilityDb.find("Lunge")), null));
		}
		return rows;
	}

	/** Abilities you cannot use right now (armor not worn, item not in the hotbar) are drawn in the "inactive" color. */
	private static int rowColor(RuneConfig cfg, AbilityTracker.State s, int normal) {
		return (cfg.dimInactive && !AbilityTracker.isActive(s.def)) ? cfg.cInactive : normal;
	}

	/** Colore della riga in cooldown: quello della crate dell'abilita' (o il colore di riserva). */
	private static int cooldownColor(RuneConfig cfg, AbilityDb.Ability a) {
		return (cfg.useAbilityColors && a != null) ? cfg.abilityColor(a) : cfg.cCooldown;
	}

	private static int readyColor(RuneConfig cfg, AbilityDb.Ability a) {
		return (cfg.useAbilityColors && cfg.readyUsesAbilityColor && a != null) ? cfg.abilityColor(a) : cfg.cReady;
	}

	/** Callback dell'HUD di gioco. */
	public static void render(MatrixStack matrices, float tickDelta) {
		RuneConfig cfg = RuneCooldownClient.config();
		MinecraftClient mc = MinecraftClient.getInstance();
		if (cfg == null || !cfg.enabled || mc.player == null || mc.options.hudHidden) {
			return;
		}
		if (mc.currentScreen instanceof SettingsScreen) {
			return; // la schermata impostazioni disegna la sua anteprima
		}
		drawPanel(matrices, cfg, buildRows(cfg, false));
	}

	public static void drawPanel(MatrixStack matrices, RuneConfig cfg, List<Row> rows) {
		lastRows = rows;
		if (rows.isEmpty()) {
			boundsX = cfg.x;
			boundsY = cfg.y;
			boundsW = 0;
			boundsH = 0;
			return;
		}

		TextRenderer font = MinecraftClient.getInstance().textRenderer;
		int rh = cfg.rowHeight;

		int maxText = 0;
		for (Row r : rows) {
			maxText = Math.max(maxText, font.getWidth(r.text));
		}
		int w = Math.max(cfg.width, maxText + 10);
		int h = rows.size() * rh + 6;

		boundsX = cfg.x;
		boundsY = cfg.y;
		boundsW = w * cfg.scale;
		boundsH = h * cfg.scale;

		matrices.push();
		matrices.translate(cfg.x, cfg.y, 0);
		matrices.scale(cfg.scale, cfg.scale, 1f);

		DrawableHelper.fill(matrices, 0, 0, w, h, cfg.backgroundArgb());
		if (cfg.showBorder) {
			DrawableHelper.fill(matrices, 0, 0, w, 1, cfg.cBorder);
			DrawableHelper.fill(matrices, 0, h - 1, w, h, cfg.cBorder);
			DrawableHelper.fill(matrices, 0, 0, 1, h, cfg.cBorder);
			DrawableHelper.fill(matrices, w - 1, 0, w, h, cfg.cBorder);
		}

		int i = 0;
		for (Row r : rows) {
			int textY = 3 + i * rh + (rh - 8) / 2;
			font.drawWithShadow(matrices, r.text, 5, textY, r.color);
			i++;
		}

		matrices.pop();
	}
}
