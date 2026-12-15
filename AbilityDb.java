package com.example.runecooldown;

import com.google.gson.Gson;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Database delle abilita' di Factions (caricato da abilities.json dentro il .jar).
 */
public final class AbilityDb {

	public static final class Ability {
		public String name;
		public String item;
		/** Cooldown in secondi per livello (indice 0 = livello I). Un solo valore = uguale per tutti i livelli. Vuoto = sconosciuto. */
		public double[] cooldowns = new double[0];
		public String[] aliases = new String[0];
		/** Crate di appartenenza (solo informativa) e colore RRGGBB associato. */
		public String crate;
		public String color;
		/**
		 * Optional regex (case-insensitive) for abilities that need two uses (e.g. Gateway: place portal 1, then portal 2).
		 * When set, the cooldown starts ONLY when a chat message matching this text arrives (e.g. "created two portals"):
		 * the first step, the failure message and the hotkey press never start it.
		 */
		public String confirm;
		/** Compiled version of confirm (null = no confirmation needed). */
		public transient Pattern confirmPattern;
		/** Colore ARGB gia' convertito (riempito al caricamento). */
		public transient int argb = 0xFFDDDDDD;

		transient String[] keys;
		transient Pattern[] patterns;

		/** Cooldown per un livello (1-based). Livello sconosciuto (0) = livello I. Ritorna -1 se non noto. */
		public double cooldownForTier(int tier) {
			if (cooldowns == null || cooldowns.length == 0) {
				return -1;
			}
			int i = tier <= 0 ? 0 : Math.min(tier, cooldowns.length) - 1;
			return cooldowns[i];
		}

		/** Livello (1-based) il cui cooldown e' piu' vicino ai secondi indicati. */
		public int tierFor(double seconds) {
			if (cooldowns == null || cooldowns.length == 0) {
				return 0;
			}
			int best = 0;
			double bestDiff = Double.MAX_VALUE;
			for (int i = 0; i < cooldowns.length; i++) {
				double d = Math.abs(cooldowns[i] - seconds);
				if (d < bestDiff) {
					bestDiff = d;
					best = i;
				}
			}
			return best + 1;
		}

		@Override
		public boolean equals(Object o) {
			return this == o;
		}

		@Override
		public int hashCode() {
			return System.identityHashCode(this);
		}
	}

	/** Abilita' trovata in un testo, con il livello letto subito dopo il nome (0 = non indicato). */
	public static final class Hit {
		public final Ability ability;
		public final int tier;
		final int nameLength;

		Hit(Ability ability, int tier, int nameLength) {
			this.ability = ability;
			this.tier = tier;
			this.nameLength = nameLength;
		}
	}

	private static final class Root {
		List<Ability> abilities = new ArrayList<>();
	}

	/** Livello scritto dopo il nome: numero romano (I-X) o cifra, es. "Swift Strike III". */
	private static final Pattern TIER = Pattern.compile(
			"^\\s*[:\\-]?\\s*(?:lv\\.?|lvl\\.?|level)?\\s*([ivx]{1,4}|\\d{1,2})(?![a-z0-9])");

	private static final List<Ability> ALL = new ArrayList<>();

	private AbilityDb() {
	}

	public static void load() {
		ALL.clear();
		try (InputStream in = AbilityDb.class.getResourceAsStream("/abilities.json")) {
			if (in == null) {
				RuneCooldownClient.LOGGER.error("abilities.json not found in the mod.");
				return;
			}
			Root root = new Gson().fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), Root.class);
			if (root != null && root.abilities != null) {
				for (Ability a : root.abilities) {
					if (a == null || a.name == null) {
						continue;
					}
					a.argb = parseHexColor(a.color, 0xFFDDDDDD);
					if (a.confirm != null && !a.confirm.trim().isEmpty()) {
						try {
							a.confirmPattern = Pattern.compile(a.confirm, Pattern.CASE_INSENSITIVE);
						} catch (Exception e) {
							RuneCooldownClient.LOGGER.warn("Invalid confirm regex for {}: {}", a.name, a.confirm);
						}
					}
					List<String> names = new ArrayList<>();
					names.add(a.name);
					if (a.aliases != null) {
						for (String al : a.aliases) {
							names.add(al);
						}
					}
					a.keys = new String[names.size()];
					a.patterns = new Pattern[names.size()];
					for (int i = 0; i < names.size(); i++) {
						a.keys[i] = norm(names.get(i));
						a.patterns[i] = buildPattern(names.get(i));
					}
					ALL.add(a);
				}
			}
			RuneCooldownClient.LOGGER.info("Loaded {} abilities.", ALL.size());
		} catch (Exception e) {
			RuneCooldownClient.LOGGER.error("Error loading abilities.json", e);
		}
	}

	public static List<Ability> all() {
		return ALL;
	}

	/** "RRGGBB", "#RRGGBB" o "AARRGGBB" -> ARGB. Se non valido ritorna il valore di riserva. */
	public static int parseHexColor(String s, int fallback) {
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

	/** Minuscolo, solo lettere e cifre. */
	public static String norm(String s) {
		if (s == null) {
			return "";
		}
		return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
	}

	/** Pattern che trova il nome come parola intera (non dentro un'altra parola). */
	private static Pattern buildPattern(String name) {
		String[] tokens = name.toLowerCase(Locale.ROOT).split("[^a-z0-9]+");
		StringBuilder sb = new StringBuilder("(?<![a-z0-9])");
		boolean first = true;
		for (String t : tokens) {
			if (t.isEmpty()) {
				continue;
			}
			if (!first) {
				sb.append("[^a-z0-9]*");
			}
			sb.append(Pattern.quote(t));
			first = false;
		}
		sb.append("(?![a-z0-9])");
		return Pattern.compile(sb.toString());
	}

	/**
	 * Tutte le abilita' il cui nome compare nel testo (che deve essere gia' in minuscolo).
	 * Se un nome e' contenuto dentro un nome piu' lungo (es. "Dash" dentro "Universal Dash", "Stomp" dentro
	 * "Chieftain Stomp") quell'occorrenza non conta: vale solo l'abilita' dal nome piu' lungo.
	 */
	public static List<Hit> hits(String lowerText) {
		List<Hit> out = new ArrayList<>();
		if (lowerText == null || lowerText.isEmpty()) {
			return out;
		}
		// 1. tutte le occorrenze di tutti i nomi
		List<int[]> spans = new ArrayList<>(); // {start, end}
		List<Ability> owners = new ArrayList<>();
		List<Integer> keyIdx = new ArrayList<>();
		for (Ability a : ALL) {
			for (int i = 0; i < a.patterns.length; i++) {
				Matcher m = a.patterns[i].matcher(lowerText);
				while (m.find()) {
					spans.add(new int[]{m.start(), m.end()});
					owners.add(a);
					keyIdx.add(i);
				}
			}
		}
		// 2. per ogni abilita' la prima occorrenza non coperta da un nome piu' lungo di un'altra abilita'
		for (Ability a : ALL) {
			for (int c = 0; c < spans.size(); c++) {
				if (owners.get(c) != a) {
					continue;
				}
				int[] sc = spans.get(c);
				boolean covered = false;
				for (int o = 0; o < spans.size() && !covered; o++) {
					if (owners.get(o) == a) {
						continue;
					}
					int[] so = spans.get(o);
					covered = so[0] <= sc[0] && so[1] >= sc[1] && (so[1] - so[0]) > (sc[1] - sc[0]);
				}
				if (!covered) {
					out.add(new Hit(a, parseTier(lowerText.substring(sc[1])), a.keys[keyIdx.get(c)].length()));
					break;
				}
			}
		}
		return out;
	}

	/** Abilita' il cui nome compare nel testo (vince il nome piu' lungo). */
	public static Ability match(String text) {
		if (text == null) {
			return null;
		}
		Hit best = null;
		for (Hit h : hits(text.toLowerCase(Locale.ROOT))) {
			if (best == null || h.nameLength > best.nameLength) {
				best = h;
			}
		}
		return best == null ? null : best.ability;
	}

	static int parseTier(String rest) {
		Matcher m = TIER.matcher(rest);
		if (!m.find()) {
			return 0;
		}
		String g = m.group(1);
		int v;
		if (Character.isDigit(g.charAt(0))) {
			v = Integer.parseInt(g);
		} else {
			v = roman(g);
		}
		return (v >= 1 && v <= 10) ? v : 0;
	}

	private static int roman(String s) {
		int total = 0;
		int prev = 0;
		for (int i = s.length() - 1; i >= 0; i--) {
			char c = s.charAt(i);
			int v = c == 'x' ? 10 : c == 'v' ? 5 : 1;
			if (v < prev) {
				total -= v;
			} else {
				total += v;
				prev = v;
			}
		}
		return total;
	}

	/** Ability with exactly this name (ignoring case and punctuation), or null. */
	public static Ability exact(String name) {
		String q = norm(name);
		if (q.isEmpty()) {
			return null;
		}
		for (Ability a : ALL) {
			if (norm(a.name).equals(q)) {
				return a;
			}
		}
		return null;
	}

	/** Ricerca per nome digitato dall'utente: esatto, poi "inizia con", poi "contiene". */
	public static Ability find(String query) {
		String q = norm(query);
		if (q.isEmpty()) {
			return null;
		}
		for (Ability a : ALL) {
			for (String k : a.keys) {
				if (k.equals(q)) {
					return a;
				}
			}
		}
		for (Ability a : ALL) {
			for (String k : a.keys) {
				if (k.startsWith(q)) {
					return a;
				}
			}
		}
		for (Ability a : ALL) {
			for (String k : a.keys) {
				if (k.contains(q)) {
					return a;
				}
			}
		}
		return null;
	}
}
