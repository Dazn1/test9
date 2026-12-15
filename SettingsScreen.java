package com.example.runecooldown;

import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.LiteralText;

/**
 * Settings screen: drag the panel to move it, mouse wheel or +/- to resize it (from its center).
 */
public class SettingsScreen extends Screen {
	private final Screen parent;

	private boolean dragging;
	private double dragDx;
	private double dragDy;
	private TextFieldWidget borderField;
	private ButtonWidget borderButton;
	private boolean paletteOpen;

	/** Basic colors offered when you click the border color square (RRGGBB). */
	private static final int[] PALETTE = {
			0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xFFAA00, 0xAAAAAA,
			0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF,
			0xFF6600, 0xFF69B4, 0x8B4513, 0x7FFF00, 0x00BFFF, 0x9B59B6, 0xD4AF37, 0x5A5A78
	};
	private static final int PAL_COLS = 8;
	private static final int PAL_CELL = 16;
	private static final int PAL_GAP = 2;
	private static final int PAL_PAD = 4;
	private static final int PAL_TITLE = 12;

	public SettingsScreen(Screen parent) {
		super(new LiteralText("Rune Cooldown"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		RuneConfig cfg = RuneCooldownClient.config();
		int cx = this.width / 2;
		int rowA = this.height - 100;
		int row0 = this.height - 76;
		int row1 = this.height - 52;
		int row2 = this.height - 28;

		// Row A: panel transparency, border on/off, border color
		int xa = cx - 163;
		this.addDrawableChild(new TransparencySlider(xa, rowA, 130, 20, cfg));
		borderButton = new ButtonWidget(xa + 134, rowA, 74, 20, label("Border", cfg.showBorder), b -> {
			cfg.showBorder = !cfg.showBorder;
			b.setMessage(label("Border", cfg.showBorder));
			cfg.save();
		});
		this.addDrawableChild(borderButton);
		borderField = new TextFieldWidget(this.textRenderer, xa + 250, rowA, 50, 20, new LiteralText("Border color"));
		borderField.setMaxLength(6);
		borderField.setText(String.format("%06X", cfg.cBorder & 0xFFFFFF));
		borderField.setChangedListener(text -> {
			if (text.matches("[0-9a-fA-F]{6}")) {
				cfg.setBorderColor(text);
			}
		});
		this.addDrawableChild(borderField);

		// Row 0: item filters
		int x0 = cx - 164;
		this.addDrawableChild(new ButtonWidget(x0, row0, 104, 20, label("Only my items", cfg.onlyOwned), b -> {
			cfg.onlyOwned = !cfg.onlyOwned;
			b.setMessage(label("Only my items", cfg.onlyOwned));
			cfg.save();
		}));
		this.addDrawableChild(new ButtonWidget(x0 + 108, row0, 104, 20, label("Only bound", cfg.onlyBound), b -> {
			cfg.onlyBound = !cfg.onlyBound;
			b.setMessage(label("Only bound", cfg.onlyBound));
			cfg.save();
		}));
		this.addDrawableChild(new ButtonWidget(x0 + 216, row0, 112, 20, label("Item type check", cfg.strictItemType), b -> {
			cfg.strictItemType = !cfg.strictItemType;
			b.setMessage(label("Item type check", cfg.strictItemType));
			cfg.save();
		}));

		// Row 1: size, position, options
		int x1 = cx - 163;
		this.addDrawableChild(new ButtonWidget(x1, row1, 20, 20, new LiteralText("-"), b -> changeScale(-0.1f)));
		this.addDrawableChild(new ButtonWidget(x1 + 24, row1, 20, 20, new LiteralText("+"), b -> changeScale(0.1f)));
		this.addDrawableChild(new ButtonWidget(x1 + 48, row1, 90, 20, new LiteralText("Reset position"), b -> {
			cfg.x = 6;
			cfg.y = 40;
			cfg.scale = 1.0f;
			cfg.save();
		}));
		this.addDrawableChild(new ButtonWidget(x1 + 142, row1, 80, 20, label("Debug", cfg.debug), b -> {
			cfg.debug = !cfg.debug;
			b.setMessage(label("Debug", cfg.debug));
			cfg.save();
		}));
		this.addDrawableChild(new ButtonWidget(x1 + 226, row1, 100, 20, label("Auto-discover", cfg.autoDiscover), b -> {
			cfg.autoDiscover = !cfg.autoDiscover;
			b.setMessage(label("Auto-discover", cfg.autoDiscover));
			cfg.save();
		}));

		// Row 2: vanilla boss bars, done
		this.addDrawableChild(new ButtonWidget(cx - 82, row2, 110, 20, label("Hide boss bars", cfg.hideVanillaBossBars), b -> {
			cfg.hideVanillaBossBars = !cfg.hideVanillaBossBars;
			b.setMessage(label("Hide boss bars", cfg.hideVanillaBossBars));
			cfg.save();
		}));
		this.addDrawableChild(new ButtonWidget(cx + 32, row2, 50, 20, new LiteralText("Done"), b -> this.close()));
	}

	/** Slider for the panel background transparency (0% = solid, 100% = invisible). */
	private static class TransparencySlider extends SliderWidget {
		private final RuneConfig cfg;

		TransparencySlider(int x, int y, int width, int height, RuneConfig cfg) {
			super(x, y, width, height, new LiteralText(""), cfg.bgTransparency / 100.0);
			this.cfg = cfg;
			updateMessage();
		}

		@Override
		protected void updateMessage() {
			setMessage(new LiteralText("Transparency: " + (int) Math.round(this.value * 100) + "%"));
		}

		@Override
		protected void applyValue() {
			cfg.bgTransparency = (int) Math.round(this.value * 100);
		}
	}

	// ---- border color palette (opens when you click the color square)

	private int rowA() {
		return this.height - 100;
	}

	private int swatchX() {
		return this.width / 2 - 163 + 303;
	}

	private boolean inSwatch(double mx, double my) {
		int x = swatchX();
		int y = rowA() + 2;
		return mx >= x && mx <= x + 18 && my >= y && my <= y + 16;
	}

	private int palW() {
		return PAL_COLS * (PAL_CELL + PAL_GAP) - PAL_GAP + PAL_PAD * 2;
	}

	private int palH() {
		int rows = (PALETTE.length + PAL_COLS - 1) / PAL_COLS;
		return rows * (PAL_CELL + PAL_GAP) - PAL_GAP + PAL_PAD * 2 + PAL_TITLE;
	}

	private int palX() {
		return swatchX() + 18 - palW();
	}

	private int palY() {
		return rowA() - 4 - palH();
	}

	private boolean inPalette(double mx, double my) {
		return mx >= palX() && mx <= palX() + palW() && my >= palY() && my <= palY() + palH();
	}

	/** Index of the palette color under the mouse, or -1. */
	private int paletteIndexAt(double mx, double my) {
		double gxD = mx - palX() - PAL_PAD;
		double gyD = my - palY() - PAL_PAD - PAL_TITLE;
		if (gxD < 0 || gyD < 0) {
			return -1;
		}
		int gx = (int) gxD;
		int gy = (int) gyD;
		if (gx % (PAL_CELL + PAL_GAP) >= PAL_CELL || gy % (PAL_CELL + PAL_GAP) >= PAL_CELL) {
			return -1;
		}
		int col = gx / (PAL_CELL + PAL_GAP);
		int row = gy / (PAL_CELL + PAL_GAP);
		if (col >= PAL_COLS) {
			return -1;
		}
		int idx = row * PAL_COLS + col;
		return idx < PALETTE.length ? idx : -1;
	}

	private void pickBorderColor(int rgb) {
		RuneConfig cfg = RuneCooldownClient.config();
		String hex = String.format("%06X", rgb);
		cfg.showBorder = true; // picking a color turns the border on, so you see the result
		cfg.setBorderColor(hex);
		if (borderButton != null) {
			borderButton.setMessage(label("Border", true));
		}
		if (borderField != null) {
			borderField.setText(hex);
		}
		cfg.save();
	}

	private void drawPalette(MatrixStack matrices, RuneConfig cfg, int mouseX, int mouseY) {
		int px = palX();
		int py = palY();
		fill(matrices, px - 1, py - 1, px + palW() + 1, py + palH() + 1, 0xFFFFFFFF);
		fill(matrices, px, py, px + palW(), py + palH(), 0xFF101018);
		this.textRenderer.drawWithShadow(matrices, "Border color", px + PAL_PAD, py + PAL_PAD, 0xFFFFFF);
		int hover = paletteIndexAt(mouseX, mouseY);
		for (int i = 0; i < PALETTE.length; i++) {
			int x = px + PAL_PAD + (i % PAL_COLS) * (PAL_CELL + PAL_GAP);
			int y = py + PAL_PAD + PAL_TITLE + (i / PAL_COLS) * (PAL_CELL + PAL_GAP);
			boolean selected = (cfg.cBorder & 0xFFFFFF) == PALETTE[i];
			int outline = i == hover ? 0xFFFFFFFF : (selected ? 0xFFFFFF55 : 0xFF404040);
			fill(matrices, x - 1, y - 1, x + PAL_CELL + 1, y + PAL_CELL + 1, outline);
			fill(matrices, x, y, x + PAL_CELL, y + PAL_CELL, 0xFF000000 | PALETTE[i]);
		}
	}

	private static LiteralText label(String name, boolean on) {
		return new LiteralText(name + ": " + (on ? "ON" : "OFF"));
	}

	/** Changes the size keeping the center of the panel where it is, so it grows/shrinks in every direction. */
	private void changeScale(float delta) {
		RuneConfig cfg = RuneCooldownClient.config();
		float oldScale = cfg.scale;
		float newScale = Math.round((oldScale + delta) * 10f) / 10f;
		newScale = Math.max(0.5f, Math.min(2.0f, newScale));
		if (newScale == oldScale) {
			return;
		}

		if (RuneHud.boundsW > 0 && RuneHud.boundsH > 0) {
			float centerX = RuneHud.boundsX + RuneHud.boundsW / 2f;
			float centerY = RuneHud.boundsY + RuneHud.boundsH / 2f;
			float baseW = RuneHud.boundsW / oldScale;
			float baseH = RuneHud.boundsH / oldScale;

			cfg.scale = newScale;
			cfg.x = Math.round(centerX - baseW * newScale / 2f);
			cfg.y = Math.round(centerY - baseH * newScale / 2f);
			cfg.clamp();

			// Aggiorno subito i limiti: la rotella puo' mandare piu' scatti prima del prossimo disegno.
			RuneHud.boundsX = cfg.x;
			RuneHud.boundsY = cfg.y;
			RuneHud.boundsW = baseW * newScale;
			RuneHud.boundsH = baseH * newScale;
		} else {
			cfg.scale = newScale;
			cfg.clamp();
		}
	}

	private boolean insidePanel(double mx, double my) {
		return RuneHud.boundsW > 0
				&& mx >= RuneHud.boundsX && mx <= RuneHud.boundsX + RuneHud.boundsW
				&& my >= RuneHud.boundsY && my <= RuneHud.boundsY + RuneHud.boundsH;
	}

	@Override
	public boolean mouseClicked(double mouseX, double mouseY, int button) {
		if (button == 0) {
			if (inSwatch(mouseX, mouseY)) {
				paletteOpen = !paletteOpen;
				return true;
			}
			if (paletteOpen) {
				int idx = paletteIndexAt(mouseX, mouseY);
				if (idx >= 0) {
					pickBorderColor(PALETTE[idx]);
					paletteOpen = false;
					return true;
				}
				if (inPalette(mouseX, mouseY)) {
					return true;
				}
				paletteOpen = false; // click anywhere else closes it
			}
		}
		if (super.mouseClicked(mouseX, mouseY, button)) {
			return true;
		}
		RuneConfig cfg = RuneCooldownClient.config();
		if (button == 0 && insidePanel(mouseX, mouseY)) {
			dragging = true;
			dragDx = mouseX - cfg.x;
			dragDy = mouseY - cfg.y;
			return true;
		}
		return false;
	}

	@Override
	public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
		if (dragging && button == 0) {
			RuneConfig cfg = RuneCooldownClient.config();
			cfg.x = (int) Math.max(0, Math.min(this.width - 20, mouseX - dragDx));
			cfg.y = (int) Math.max(0, Math.min(this.height - 20, mouseY - dragDy));
			return true;
		}
		return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
	}

	@Override
	public boolean mouseReleased(double mouseX, double mouseY, int button) {
		boolean wasDragging = dragging;
		dragging = false;
		boolean handled = super.mouseReleased(mouseX, mouseY, button);
		RuneCooldownClient.config().save(); // also saves the transparency slider
		return wasDragging || handled;
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
		changeScale(amount > 0 ? 0.1f : -0.1f);
		return true;
	}

	@Override
	public void render(MatrixStack matrices, int mouseX, int mouseY, float delta) {
		RuneConfig cfg = RuneCooldownClient.config();
		this.renderBackground(matrices);

		RuneHud.drawPanel(matrices, cfg, RuneHud.buildRows(cfg, true));

		int cx = this.width / 2;
		drawCenteredText(matrices, this.textRenderer, new LiteralText("Rune Cooldown - Settings"), cx, 8, 0xFFFFFF);
		drawCenteredText(matrices, this.textRenderer,
				new LiteralText("Drag the panel to move it | Mouse wheel or +/- to resize"),
				cx, 20, 0xAAAAAA);
		drawCenteredText(matrices, this.textRenderer,
				new LiteralText("Size: " + Math.round(cfg.scale * 100) + "% (max 200%)"), cx, 32, 0xAAAAAA);

		// border color label + swatch next to the hex field
		int rowA = this.height - 100;
		int xa = cx - 163;
		this.textRenderer.drawWithShadow(matrices, "Color #", xa + 212, rowA + 6, 0xAAAAAA);
		fill(matrices, xa + 303, rowA + 2, xa + 321, rowA + 18, 0xFFFFFFFF);
		fill(matrices, xa + 304, rowA + 3, xa + 320, rowA + 17, cfg.cBorder);

		super.render(matrices, mouseX, mouseY, delta);

		if (paletteOpen) {
			drawPalette(matrices, cfg, mouseX, mouseY);
		}
	}

	@Override
	public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
		if (keyCode == 256 && paletteOpen) { // ESC closes the palette first
			paletteOpen = false;
			return true;
		}
		return super.keyPressed(keyCode, scanCode, modifiers);
	}

	@Override
	public void tick() {
		if (borderField != null) {
			borderField.tick();
		}
	}

	@Override
	public boolean shouldPause() {
		return false;
	}

	/** Closes the screen (called by the "Done" button and by ESC). */
	public void close() {
		RuneCooldownClient.config().save();
		this.client.setScreen(this.parent);
	}
}
