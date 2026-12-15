package com.example.runecooldown;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Configurazione salvata in config/runecooldown.json
 */
public class RuneConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final String OLD_TIME_REGEX = "(\\d+(?:[.,]\\d+)?)\\s*s";
	private static final String DEFAULT_TIME_REGEX = "(\\d+(?:[.,]\\d+)?)\\s*s(?![a-zA-Z])";

	public static final int CONFIG_VERSION = 3;

	/** Used to migrate old config files (e.g. 2 = "ready" text uses the ability color). */
	public int configVersion = 0;

	/** Mostra o nasconde l'HUD. */
	public boolean enabled = true;

	/** Scrive in chat i titoli delle boss bar non riconosciute (una volta per tipo) e le abilita' rilevate. */
	public boolean debug = true;

	/** Se true, ogni abilita' vista in una boss bar viene aggiunta da sola al pannello. */
	public boolean autoDiscover = true;

	/** Se true mostra solo le abilita' scritte negli item che hai (o quelle in cooldown). */
	public boolean onlyOwned = true;

	/** If true only abilities that are in your /binds are shown (the mod learns them when you open /binds). */
	public boolean onlyBound = true;

	/**
	 * If true, abilities you cannot use right now (armor not worn, or item in the 27 upper inventory slots / off hand
	 * instead of the hotbar) are drawn in colorInactive instead of their own color.
	 */
	public boolean dimInactive = true;

	/** If true, abilities you cannot use right now (the white rows) are moved to the bottom of the panel. */
	public boolean inactiveLast = true;

	/** Text for an ability you cannot use right now (armor not worn / item not in the hotbar): no "ready" there. */
	public String inactiveFormat = "{name}";

	/** Text color (AARRGGBB) for abilities you cannot use right now. */
	public String colorInactive = "FFFFFFFF";

	/** Abilities known to be in your /binds (filled by the mod, you do not need to edit this). */
	public List<String> boundAbilities = new ArrayList<>();

	/** If true, pressing a bound hotkey while /binds is open starts the cooldown (backup if the server sends no message). */
	public boolean detectHotkeys = true;

	/** Seconds of the armor warm-up after equipping (used when the chat message has no time). */
	public double warmupSeconds = 7.5;

	/** Text while the armor warm-up runs. Placeholders: {name} and {time}. */
	public String warmupFormat = "{name} warming up ({time})";

	/** Se true l'abilita' conta solo se e' scritta su un item del tipo giusto (es. Swift Strike sui gambali). */
	public boolean strictItemType = true;

	/** Dove cercare gli item: "inventory" (tutto), "hotbar" (armatura + hotbar), "equipped" (armatura + item in mano). */
	public String scanScope = "inventory";

	/** Livello (tier) forzato per abilita', es. {"Sneeze": 1, "Flurry": 3}. Se manca viene dedotto dal tempo. */
	public Map<String, Integer> tiers = new LinkedHashMap<>();

	/** Testo quando pronta / in cooldown. Segnaposto: {name} e {time}. */
	public String readyFormat = "{name} ready";
	public String cooldownFormat = "{name} ({time})";

	/** Regex per leggere i secondi dal titolo della boss bar (gruppo 1 = numero). */
	public String timeRegex = DEFAULT_TIME_REGEX;

	/** Dai quanti secondi mostrare il formato m:ss. 0 = mostra sempre i secondi (es. 150s). */
	public int minutesFrom = 0;

	/** Se true la barra della boss bar rappresenta il progresso (0 -> 100) invece del tempo rimanente. */
	public boolean invertBar = false;

	/** Se true nasconde TUTTE le boss bar vanilla (comprese quelle che non sono abilita'). */
	public boolean hideVanillaBossBars = false;

	/** Posizione (pixel dall'angolo in alto a sinistra), larghezza minima, altezza riga, scala. */
	public int x = 6;
	public int y = 40;
	public int width = 90;
	public int rowHeight = 11;
	public int maxRows = 14;
	public float scale = 1.0f;

	public boolean showBorder = true;

	/** Panel background transparency in percent: 0 = fully opaque, 100 = invisible. */
	public int bgTransparency = 37;

	/** Colori in esadecimale AARRGGBB (o RRGGBB). */
	public String colorBackground = "A0101018";
	public String colorBorder = "FF5A5A78";
	public String colorReady = "FF55FF55";
	public String colorCooldown = "FFFFAA00";

	/** Se true le abilita' in cooldown usano il colore della loro crate (colorCooldown resta come colore di riserva). */
	public boolean useAbilityColors = true;

	/** Se true anche la scritta "ready" usa il colore dell'abilita' invece del verde. */
	public boolean readyUsesAbilityColor = true;

	/** Colori personalizzati per abilita', es. {"High on Love": "FF69B4"}. Hanno la precedenza. */
	public Map<String, String> colorOverrides = new LinkedHashMap<>();

	private transient Pattern timePattern;
	public transient int cBackground;
	public transient int cBorder;
	public transient int cReady;
	public transient int cCooldown;
	public transient int cInactive;

	public Pattern timePattern() {
		return timePattern;
	}

	/** Background color with the transparency chosen in the settings applied. */
	public int backgroundArgb() {
		int alpha = Math.round(255f * (100 - bgTransparency) / 100f);
		return (alpha << 24) | (cBackground & 0x00FFFFFF);
	}

	/** Sets the border color from "RRGGBB" (always fully opaque) and keeps the config text in sync. */
	public void setBorderColor(String hex) {
		cBorder = parseColor(hex, cBorder) | 0xFF000000;
		colorBorder = String.format(Locale.ROOT, "%08X", cBorder);
	}

	/** Colore dell'abilita': prima la config (colorOverrides), poi quello della sua crate. */
	public int abilityColor(AbilityDb.Ability a) {
		if (colorOverrides != null) {
			String key = AbilityDb.norm(a.name);
			for (Map.Entry<String, String> e : colorOverrides.entrySet()) {
				if (AbilityDb.norm(e.getKey()).equals(key)) {
					return AbilityDb.parseHexColor(e.getValue(), a.argb);
				}
			}
		}
		return a.argb;
	}

	/** Livello forzato per un'abilita' (0 = nessuno). */
	public int forcedTier(String abilityName) {
		String key = AbilityDb.norm(abilityName);
		for (Map.Entry<String, Integer> e : tiers.entrySet()) {
			if (AbilityDb.norm(e.getKey()).equals(key) && e.getValue() != null) {
				return Math.max(0, e.getValue());
			}
		}
		return 0;
	}

	private void compile() {
		if (tiers == null) tiers = new LinkedHashMap<>();
		if (readyFormat == null) readyFormat = "{name} ready";
		if (cooldownFormat == null) cooldownFormat = "{name} ({time})";
		if (scanScope == null) scanScope = "inventory";
		if (colorOverrides == null) colorOverrides = new LinkedHashMap<>();
		if (boundAbilities == null) boundAbilities = new ArrayList<>();
		if (warmupFormat == null) warmupFormat = "{name} warming up ({time})";
		if (configVersion < 2) {
			// older configs saved "ready" in plain green: switch to the ability color
			readyUsesAbilityColor = true;
		}
		configVersion = CONFIG_VERSION;
		// la vecchia regex dei secondi leggeva anche "2 S" in "Key 2 Smoke": la sostituiamo con quella precisa
		if (timeRegex == null || OLD_TIME_REGEX.equals(timeRegex)) timeRegex = DEFAULT_TIME_REGEX;
		try {
			timePattern = Pattern.compile(timeRegex);
		} catch (PatternSyntaxException | NullPointerException e) {
			RuneCooldownClient.LOGGER.warn("Invalid timeRegex, using the default one.");
			timeRegex = DEFAULT_TIME_REGEX;
			timePattern = Pattern.compile(DEFAULT_TIME_REGEX);
		}
		cBackground = parseColor(colorBackground, 0xA0101018);
		cBorder = parseColor(colorBorder, 0xFF5A5A78);
		cReady = parseColor(colorReady, 0xFF55FF55);
		cCooldown = parseColor(colorCooldown, 0xFFFFAA00);
		if (colorInactive == null) colorInactive = "FFFFFFFF";
		if (inactiveFormat == null) inactiveFormat = "{name}";
		cInactive = parseColor(colorInactive, 0xFFFFFFFF);
		clamp();
	}

	public void clamp() {
		if (maxRows < 1) maxRows = 1;
		if (rowHeight < 9) rowHeight = 9;
		if (width < 40) width = 40;
		if (scale < 0.5f) scale = 0.5f;
		if (scale > 2.0f) scale = 2.0f;
		if (bgTransparency < 0) bgTransparency = 0;
		if (bgTransparency > 100) bgTransparency = 100;
		if (x < 0) x = 0;
		if (y < 0) y = 0;
	}

	private static int parseColor(String s, int fallback) {
		if (s == null) {
			return fallback;
		}
		String t = s.trim();
		if (t.startsWith("#")) {
			t = t.substring(1);
		}
		try {
			long v = Long.parseLong(t, 16);
			if (t.length() <= 6) {
				v |= 0xFF000000L;
			}
			return (int) v;
		} catch (NumberFormatException e) {
			return fallback;
		}
	}

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("runecooldown.json");
	}

	public void save() {
		clamp();
		try {
			Path f = file();
			Files.createDirectories(f.getParent());
			Files.writeString(f, GSON.toJson(this));
		} catch (IOException e) {
			RuneCooldownClient.LOGGER.warn("Could not save the config: {}", e.toString());
		}
	}

	public static RuneConfig load() {
		RuneConfig cfg = null;
		Path f = file();
		if (Files.exists(f)) {
			try {
				cfg = GSON.fromJson(Files.readString(f), RuneConfig.class);
			} catch (Exception e) {
				RuneCooldownClient.LOGGER.warn("Unreadable config, using the defaults: {}", e.toString());
			}
		}
		if (cfg == null) {
			cfg = new RuneConfig();
		}
		cfg.compile();
		cfg.save();
		return cfg;
	}
}
