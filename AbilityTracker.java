package com.example.runecooldown;

import com.example.runecooldown.mixin.BossBarHudAccessor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.hud.ClientBossBar;
import net.minecraft.client.item.TooltipContext;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.text.LiteralText;
import net.minecraft.text.Text;
import net.minecraft.util.registry.Registry;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Keeps the state of the abilities:
 * - which abilities you really have (read from the item tooltips in your inventory);
 * - which abilities are bound in the server /binds system (learned from the boss bars);
 * - how long until each cooldown ends, counted locally even while /binds is closed;
 * - the warm-up (7.5s) that armor runes have right after you equip them.
 *
 * Cooldown sources: boss bars (when /binds is open), chat/action bar messages, and the hotkey you press while /binds is open.
 */
public final class AbilityTracker {

	public static final class State {
		public final AbilityDb.Ability def;
		public boolean active;
		/** Seconds left of the cooldown, or -1 if ready. */
		public double remaining = -1;
		public float percent;
		/** Level (1-based), 0 = unknown. */
		public int tier;
		boolean tierFixed;
		/** Moment (ms) when the cooldown ends, 0 = ready. */
		long endMs;
		/** Moment (ms) when we started the cooldown from a message / hotkey. */
		long startedMs;

		/** True while the armor warm-up (after equipping) is running. */
		public boolean warming;
		/** Seconds left of the warm-up, or -1. */
		public double warmRemaining = -1;
		long warmEndMs;

		State(AbilityDb.Ability def) {
			this.def = def;
			int forced = RuneCooldownClient.config().forcedTier(def.name);
			if (forced > 0) {
				this.tier = forced;
				this.tierFixed = true;
			}
		}
	}

	private static final class BarInfo {
		final double seconds;
		final float percent;

		BarInfo(double seconds, float percent) {
			this.seconds = seconds;
			this.percent = percent;
		}
	}

	/** One boss bar of the /binds screen: the key label ("Right Button", "f", "Tab"...) and the abilities on it. */
	private static final class BindSlot {
		final String label;
		final List<AbilityDb.Ability> abilities = new ArrayList<>();

		BindSlot(String label) {
			this.label = label;
		}
	}

	private static final Pattern MIN_SEC = Pattern.compile("(\\d+)\\s*m(?:in)?\\s*(\\d+)\\s*s(?![a-zA-Z])");
	private static final Pattern MIN_ONLY = Pattern.compile("(\\d+)\\s*m(?:in)?(?![a-zA-Z])");
	private static final Pattern CLOCK = Pattern.compile("(\\d{1,3}):(\\d{2})");
	private static final Pattern USED = Pattern.compile(
			"(?i)\\byou(?:'ve|\\s+have)?\\s+(?:just\\s+)?(?:used|activated|cast|unleashed|triggered)\\b");
	/** "Your Helmet's Seasonal Rune is warming up ... (7.5s)" */
	private static final Pattern WARMUP = Pattern.compile(
			"your\\s+(helmet|chestplate|leggings|boots)['\\u2018\\u2019]?s?\\s+seasonal\\s+rune\\s+is\\s+warming\\s+up");
	private static final Pattern SECONDS = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*s(?![a-z])");
	/** Words that mean "this message is NOT an ability being used". */
	private static final Pattern DENY = Pattern.compile(
			"cooldown|cool\\s*down|not ready|\\bready\\b|can't|cannot|unable|\\bwait\\b|warming|unlock|received|obtained"
					+ "|equipped|removed|applied|\\bbound\\b|\\bbind|hotkey|assigned|you need|require|can\\s+not|obstruct");
	/** "Bonesaw III | \u2714 You unleashed a chain of bones!" = the server confirms the ability was used. */
	private static final Pattern OK_MARK = Pattern.compile("\\|\\s*[\\u2713\\u2714\\u2705]");
	/** "Gateway V | \u2717 You can not place a portal here, the location is obstructed." = the ability did NOT work. */
	private static final Pattern FAIL_MARK = Pattern.compile(
			"\\|\\s*[\\u2717\\u2718\\u2715\\u2716\\u274c]|can\\s*not\\s+(?:place|use|create)|obstructed|not enough space|no space");

	/** After starting from a message/hotkey we ignore for a few seconds the boss bars "without time" (the server may be late). */
	private static final long READY_GRACE_MS = 3000;
	/** /binds counts as "recently open" for this long after the last boss bar was seen. */
	private static final long RECENT_BINDS_MS = 4000;
	/** The boss bars must be gone for this long before we consider /binds closed. */
	private static final long BINDS_CLOSE_MS = 1500;
	/** Two starts of the same ability closer than this are the same use (message + hotkey). */
	private static final long DEDUPE_MS = 1500;

	// Slot kinds (for armor the values match the index in PlayerInventory.armor)
	private static final int K_FEET = 0;
	private static final int K_LEGS = 1;
	private static final int K_CHEST = 2;
	private static final int K_HEAD = 3;
	private static final int K_OTHER = 10;

	private static final Map<AbilityDb.Ability, State> STATES = new LinkedHashMap<>();
	/** Abilities found in items -> level read from the description (0 = not written). */
	private static final Map<AbilityDb.Ability, Integer> OWNED = new LinkedHashMap<>();
	/** Abilities found on the armor you are wearing. */
	private static final Set<AbilityDb.Ability> EQUIPPED = new HashSet<>();
	/** Abilities found on worn armor or in the 9 hotbar slots (items you can actually use right now). */
	private static final Set<AbilityDb.Ability> ACTIVE = new HashSet<>();
	/** Abilities that are in your /binds (learned from the boss bars, saved in the config). */
	private static final Set<AbilityDb.Ability> BOUND = new HashSet<>();
	private static final Set<AbilityDb.Ability> SESSION = new HashSet<>();
	/** Armor piece ("helmet", "chestplate", "leggings", "boots") -> moment (ms) when its warm-up ends. */
	private static final Map<String, Long> WARM_END = new HashMap<>();
	private static final Set<String> SEEN_UNKNOWN = new HashSet<>();
	private static final Set<String> SEEN_MESSAGES = new HashSet<>();
	private static final Set<AbilityDb.Ability> SEEN_KNOWN = new HashSet<>();

	private static final Map<String, InputUtil.Key> KEYS = new HashMap<>();
	private static boolean keysBuilt;
	private static final Set<Integer> PREV_DOWN = new HashSet<>();

	private static int scanCounter;
	private static String lastOwnedSig = "";
	private static boolean session;
	private static boolean boundDirty;
	private static boolean warnedNoBinds;
	private static long lastBarSeenMs;
	/** Hotbar slot (0-8) that was selected on the previous tick, -1 = unknown. */
	private static int prevSlot = -1;

	private AbilityTracker() {
	}

	public static List<State> states() {
		return new ArrayList<>(STATES.values());
	}

	/** Is this ability in your /binds? (the HUD only shows bound abilities) */
	public static boolean isBound(AbilityDb.Ability a) {
		return BOUND.contains(a);
	}

	/** Is this an armor ability (helmet, chestplate, leggings or boots)? */
	public static boolean isArmorAbility(AbilityDb.Ability a) {
		return pieceOf(a.item) != null;
	}

	/** Is this ability on armor you are wearing right now? */
	public static boolean isEquipped(AbilityDb.Ability a) {
		return EQUIPPED.contains(a);
	}

	/**
	 * Can you use this ability right now? Armor abilities need the piece to be worn; every other ability needs the item
	 * to be in the hotbar. Items in the 27 upper inventory slots or in the off hand do not count.
	 */
	public static boolean isActive(AbilityDb.Ability a) {
		return pieceOf(a.item) != null ? EQUIPPED.contains(a) : ACTIVE.contains(a);
	}

	/** Loads the bound abilities saved in the config. */
	public static void loadBound() {
		RuneConfig cfg = RuneCooldownClient.config();
		BOUND.clear();
		if (cfg != null && cfg.boundAbilities != null) {
			for (String n : cfg.boundAbilities) {
				AbilityDb.Ability a = AbilityDb.exact(n);
				if (a != null) {
					BOUND.add(a);
				}
			}
		}
	}

	private static void saveBound(RuneConfig cfg) {
		List<String> names = new ArrayList<>();
		for (AbilityDb.Ability a : BOUND) {
			names.add(a.name);
		}
		Collections.sort(names);
		cfg.boundAbilities = names;
		cfg.save();
	}

	// ------------------------------------------------------------------ tick

	public static void tick(MinecraftClient client) {
		RuneConfig cfg = RuneCooldownClient.config();
		if (cfg == null) {
			return;
		}
		if (client.player == null || client.inGameHud == null) {
			STATES.clear();
			OWNED.clear();
			EQUIPPED.clear();
			ACTIVE.clear();
			WARM_END.clear();
			SESSION.clear();
			PREV_DOWN.clear();
			session = false;
			prevSlot = -1;
			lastOwnedSig = "";
			scanCounter = 0;
			return;
		}
		long now = System.currentTimeMillis();

		// 1. what I have in my items (once per second)
		if (scanCounter-- <= 0) {
			scanCounter = 20;
			try {
				scanInventory(client, cfg);
			} catch (Exception e) {
				RuneCooldownClient.LOGGER.warn("Item scan failed: {}", e.toString());
			}
		}

		// 2. owned abilities (read from the items): they show up in the panel by themselves
		for (Map.Entry<AbilityDb.Ability, Integer> e : OWNED.entrySet()) {
			State s = STATES.computeIfAbsent(e.getKey(), State::new);
			if (!s.tierFixed && e.getValue() > 0) {
				s.tier = e.getValue();
			}
		}

		// 3. boss bars (only visible while the /binds system is open)
		Map<UUID, ClientBossBar> bars = ((BossBarHudAccessor) client.inGameHud.getBossBarHud()).getBossBars();
		Map<AbilityDb.Ability, BarInfo> seen = new HashMap<>();
		List<BindSlot> slots = new ArrayList<>();
		boolean anyBar = false;
		for (ClientBossBar bar : bars.values()) {
			String title = bar.getName().getString().replaceAll("\u00a7.", "").trim();

			// "Right Button: Dash" / "2: Smoke Out, Swift Strike" -> key label + abilities
			String label = "";
			String rest = title;
			int colon = title.indexOf(':');
			if (colon > 0 && colon <= 16 && colon + 1 < title.length()
					&& Character.isWhitespace(title.charAt(colon + 1))
					&& title.substring(0, colon).indexOf('(') < 0) {
				label = title.substring(0, colon).trim();
				rest = title.substring(colon + 1);
			}

			BindSlot slot = new BindSlot(label);
			for (String seg : rest.split(",\\s+")) {
				AbilityDb.Ability def = AbilityDb.match(seg);
				if (def == null) {
					continue;
				}
				seen.put(def, new BarInfo(parseSeconds(seg, cfg), bar.getPercent()));
				slot.abilities.add(def);
			}
			if (slot.abilities.isEmpty()) {
				if (cfg.debug) {
					debugUnknown(client, title, bar.getPercent());
				}
				continue;
			}
			anyBar = true;
			if (!label.isEmpty()) {
				slots.add(slot);
			}
		}

		// 3b. learn which abilities are bound: everything we see while /binds is open
		if (anyBar) {
			lastBarSeenMs = now;
			if (!session) {
				session = true;
				SESSION.clear();
			}
			for (AbilityDb.Ability a : seen.keySet()) {
				SESSION.add(a);
				if (BOUND.add(a)) {
					boundDirty = true;
				}
			}
		} else if (session && now - lastBarSeenMs > BINDS_CLOSE_MS) {
			// /binds closed: what we saw is the complete list (this also removes abilities you unbound)
			session = false;
			if (!BOUND.equals(SESSION)) {
				BOUND.clear();
				BOUND.addAll(SESSION);
				boundDirty = true;
			}
			SESSION.clear();
		}

		for (Map.Entry<AbilityDb.Ability, BarInfo> e : seen.entrySet()) {
			AbilityDb.Ability def = e.getKey();
			BarInfo info = e.getValue();
			boolean cooling = info.seconds > 0.05;

			State s = STATES.get(def);
			if (s == null) {
				if (!cfg.autoDiscover) {
					continue;
				}
				// A boss bar without time is just an ability bound in /binds: if you don't own it we don't need it.
				if (cfg.onlyOwned && !cooling) {
					continue;
				}
				s = new State(def);
				STATES.put(def, s);
			}

			if (cooling) {
				if (!s.tierFixed && !s.active && s.tier == 0 && def.cooldowns.length > 1) {
					s.tier = def.tierFor(info.seconds);
				}
				s.endMs = now + (long) (info.seconds * 1000);
			} else if (info.seconds >= 0) {
				s.endMs = 0;
			} else if (now - s.startedMs > READY_GRACE_MS) {
				// title with just the name: the ability is ready
				s.endMs = 0;
			}

			if (cfg.debug && SEEN_KNOWN.add(def)) {
				say(client, "[RuneCD] recognized: " + def.name + " (" + def.item + ")"
						+ (info.seconds >= 0 ? ", time read: " + info.seconds + "s" : ", no time in the title (ready)")
						+ (s.tier > 0 ? ", level " + s.tier : ""));
			}
		}

		// 3c. hotkey pressed while /binds is open = ability used (works even if the server sends no message)
		if (cfg.detectHotkeys && client.currentScreen == null && !slots.isEmpty()) {
			try {
				detectHotkeys(client, slots, seen, now);
			} catch (Throwable t) {
				RuneCooldownClient.LOGGER.warn("Hotkey detection failed: {}", t.toString());
			}
		} else {
			PREV_DOWN.clear();
		}

		// 4. local countdown, warm-up and cleanup
		Iterator<Map.Entry<AbilityDb.Ability, State>> it = STATES.entrySet().iterator();
		while (it.hasNext()) {
			State s = it.next().getValue();
			if (s.endMs > now) {
				s.active = true;
				s.remaining = (s.endMs - now) / 1000.0;
			} else {
				s.active = false;
				s.remaining = -1;
				s.endMs = 0;
			}

			String piece = pieceOf(s.def.item);
			Long we = piece == null ? null : WARM_END.get(piece);
			if (we != null && we > now && EQUIPPED.contains(s.def)) {
				s.warmEndMs = we;
				s.warming = true;
				s.warmRemaining = (we - now) / 1000.0;
			} else {
				s.warmEndMs = 0;
				s.warming = false;
				s.warmRemaining = -1;
			}

			boolean keep = OWNED.containsKey(s.def) || s.active || !cfg.onlyOwned;
			if (!keep) {
				it.remove();
			}
		}

		prevSlot = client.player.getInventory().selectedSlot;

		if (boundDirty) {
			boundDirty = false;
			saveBound(cfg);
		}
	}

	// ------------------------------------------------------------------ hotkeys

	private static void detectHotkeys(MinecraftClient client, List<BindSlot> slots,
	                                  Map<AbilityDb.Ability, BarInfo> seen, long now) {
		long handle = client.getWindow().getHandle();
		Set<Integer> down = new HashSet<>();
		for (BindSlot b : slots) {
			InputUtil.Key key = keyForLabel(b.label);
			if (key == null) {
				continue;
			}
			boolean mouse = key.getCategory() == InputUtil.Type.MOUSE;
			boolean pressed = mouse
					? GLFW.glfwGetMouseButton(handle, key.getCode()) == GLFW.GLFW_PRESS
					: InputUtil.isKeyPressed(handle, key.getCode());
			if (!pressed) {
				continue;
			}
			int id = (mouse ? 1000 : 0) + key.getCode();
			down.add(id);
			if (PREV_DOWN.contains(id)) {
				continue; // key held down, not a new press
			}
			// Number keys 1-9 work through the hotbar: if that slot is already selected nothing changes,
			// the server gets no packet and the ability is NOT used, so we must not start a cooldown.
			if (!mouse && key.getCode() >= GLFW.GLFW_KEY_1 && key.getCode() <= GLFW.GLFW_KEY_9
					&& prevSlot == key.getCode() - GLFW.GLFW_KEY_1) {
				debug("[RuneCD] hotkey \"" + b.label + "\": that hotbar slot was already selected, "
						+ "no cooldown from the key: waiting for the chat message that confirms the use");
				continue;
			}
			for (AbilityDb.Ability a : b.abilities) {
				if (a.confirmPattern != null) {
					// two-step ability (Gateway): the key press proves nothing, wait for the final chat message
					debug("[RuneCD] hotkey \"" + b.label + "\": " + a.name + " needs the chat confirmation, no cooldown from the key");
					continue;
				}
				BarInfo info = seen.get(a);
				if (info != null && info.seconds > 0.05) {
					continue; // the server says it is on cooldown: the press did nothing
				}
				State s = STATES.get(a);
				if (s == null || !OWNED.containsKey(a) || s.active || s.warming) {
					continue; // not mine, already cooling down, or still warming up
				}
				if (startCooldown(a, 0, now)) {
					debug("[RuneCD] hotkey \"" + b.label + "\": cooldown started for " + a.name);
				}
			}
		}
		PREV_DOWN.clear();
		PREV_DOWN.addAll(down);
	}

	/** Finds the key from the label shown by the server, using Minecraft's own key names ("Right Button", "Tab", "f"...). */
	private static InputUtil.Key keyForLabel(String label) {
		String l = label == null ? "" : label.trim().toLowerCase(Locale.ROOT);
		if (l.isEmpty()) {
			return null;
		}
		if (!keysBuilt) {
			keysBuilt = true;
			for (int code = 32; code <= 348; code++) {
				addKey(InputUtil.Type.KEYSYM, code);
			}
			for (int btn = 0; btn <= 7; btn++) {
				addKey(InputUtil.Type.MOUSE, btn);
			}
		}
		return KEYS.get(l);
	}

	private static void addKey(InputUtil.Type type, int code) {
		try {
			InputUtil.Key k = type.createFromCode(code);
			String n = k.getLocalizedText().getString().toLowerCase(Locale.ROOT).trim();
			if (!n.isEmpty()) {
				KEYS.putIfAbsent(n, k);
			}
		} catch (Exception ignored) {
			// invalid code: skip
		}
	}

	// ------------------------------------------------------------------ messages

	/** Called for every message that reaches the chat HUD (see ChatHudMixin). */
	public static void onChat(String raw) {
		onMessage(raw, false);
	}

	/** Called for every game message packet, also the action bar (see ClientPlayNetworkHandlerMixin). */
	public static void onPacketMessage(String raw, boolean notPlayerChat) {
		onMessage(raw, notPlayerChat);
	}

	private static void onMessage(String raw, boolean allowWeak) {
		RuneConfig cfg = RuneCooldownClient.config();
		if (cfg == null || !cfg.enabled || raw == null) {
			return;
		}
		String line = raw.replaceAll("\u00a7.", "").toLowerCase(Locale.ROOT).trim();
		if (line.isEmpty() || line.startsWith("[runecd]")) {
			return;
		}
		long now = System.currentTimeMillis();

		// "Your Helmet's Seasonal Rune is warming up ... (7.5s)"
		Matcher w = WARMUP.matcher(line);
		if (w.find()) {
			String piece = w.group(1);
			double secs = cfg.warmupSeconds;
			Matcher t = SECONDS.matcher(line.substring(w.end()));
			if (t.find()) {
				try {
					secs = Double.parseDouble(t.group(1).replace(',', '.'));
				} catch (NumberFormatException ignored) {
					// keep the default
				}
			}
			if (secs > 0 && secs < 60) {
				Long prev = WARM_END.get(piece);
				WARM_END.put(piece, now + (long) (secs * 1000));
				if (prev == null || prev < now) {
					debug("[RuneCD] warm-up started: " + piece + " (" + secs + "s)");
				}
			}
			return;
		}

		List<AbilityDb.Hit> hits = AbilityDb.hits(line);
		if (hits.isEmpty()) {
			return;
		}

		boolean strong = USED.matcher(line).find() || OK_MARK.matcher(line).find();
		boolean failed = FAIL_MARK.matcher(line).find();
		boolean bindsRecentlyOpen = now - lastBarSeenMs < RECENT_BINDS_MS;
		boolean deny = DENY.matcher(line).find();
		boolean started = false;

		for (AbilityDb.Hit h : hits) {
			boolean owned = OWNED.containsKey(h.ability);
			boolean cdMessage = allowWeak && owned && line.contains("cooldown") && hits.size() == 1;
			if (h.ability.confirmPattern != null) {
				// two-step ability (Gateway): ONLY the final message starts the cooldown.
				// "First portal location set..." and "You can not place a portal here..." are ignored.
				if (!failed && h.ability.confirmPattern.matcher(line).find()) {
					started |= startCooldown(h.ability, h.tier, now);
				} else if (cdMessage) {
					started |= syncFromMessage(h.ability, line, cfg, now);
				}
				continue;
			}
			if (strong && !failed) {
				// "You used your ..." / "Bonesaw III | \u2714 You unleashed a chain of bones!"
				started |= startCooldown(h.ability, h.tier, now);
			} else if (!failed && allowWeak && owned && bindsRecentlyOpen && !deny) {
				// system / action bar message that names one of my abilities right after I used /binds
				started |= startCooldown(h.ability, h.tier, now);
			} else if (cdMessage) {
				// "... on cooldown (35s)": use the time the server gives us
				started |= syncFromMessage(h.ability, line, cfg, now);
			}
		}

		if (!started && allowWeak) {
			String shape = line.replaceAll("\\d+", "#");
			if (SEEN_MESSAGES.add(shape)) {
				String shown = raw.replaceAll("\u00a7.", "");
				debug("[RuneCD] message names an ability but was not treated as a use: \""
						+ (shown.length() > 110 ? shown.substring(0, 110) + "..." : shown) + "\"");
			}
		}
	}

	/** Reads the remaining time from a message like "... on cooldown (35s)" and sets the cooldown to it. */
	private static boolean syncFromMessage(AbilityDb.Ability def, String line, RuneConfig cfg, long now) {
		double secs = parseSeconds(line, cfg);
		if (secs <= 0.05) {
			return false;
		}
		State s = STATES.get(def);
		if (s == null) {
			s = new State(def);
			STATES.put(def, s);
		}
		s.startedMs = now;
		s.endMs = now + (long) (secs * 1000);
		return true;
	}

	private static boolean startCooldown(AbilityDb.Ability def, int tierFromText, long now) {
		State s = STATES.get(def);
		if (s == null) {
			s = new State(def);
			STATES.put(def, s);
		}
		if (s.endMs > now && now - s.startedMs < DEDUPE_MS) {
			return true; // same use already registered by another source
		}
		if (!s.tierFixed) {
			if (tierFromText > 0) {
				s.tier = tierFromText;
			} else if (s.tier == 0 && OWNED.containsKey(def) && OWNED.get(def) > 0) {
				s.tier = OWNED.get(def);
			}
		}
		double cd = def.cooldownForTier(s.tier);
		if (cd < 2) {
			return false; // unknown cooldown or too short to matter
		}
		s.startedMs = now;
		s.endMs = now + (long) (cd * 1000);
		s.active = true;
		s.remaining = cd;
		if (BOUND.add(def)) {
			boundDirty = true; // if I could use it, it is bound
		}
		debug("[RuneCD] cooldown started: " + def.name + " (" + (long) cd + "s)");
		return true;
	}

	// ------------------------------------------------------------------ item scan

	private static void scanInventory(MinecraftClient client, RuneConfig cfg) {
		PlayerEntity player = client.player;
		PlayerInventory inv = player.getInventory();
		Map<AbilityDb.Ability, Integer> found = new LinkedHashMap<>();
		Set<AbilityDb.Ability> armorFound = new HashSet<>();
		Set<AbilityDb.Ability> activeFound = new HashSet<>();
		Map<AbilityDb.Ability, Set<String>> where = new LinkedHashMap<>();

		for (int i = 0; i < inv.armor.size(); i++) {
			scanStack(player, inv.armor.get(i), i, cfg, found, armorFound, activeFound, where, "worn"); // 0 boots, 1 leggings, 2 chestplate, 3 helmet
		}
		for (int i = 0; i < inv.offHand.size(); i++) {
			scanStack(player, inv.offHand.get(i), K_OTHER, cfg, found, null, null, where, "offhand"); // off hand: not "active"
		}
		String scope = cfg.scanScope == null ? "inventory" : cfg.scanScope.toLowerCase(Locale.ROOT);
		for (int i = 0; i < inv.main.size(); i++) {
			if (scope.equals("equipped") && i != inv.selectedSlot) {
				continue;
			}
			if (scope.equals("hotbar") && i >= 9) {
				continue;
			}
			scanStack(player, inv.main.get(i), K_OTHER, cfg, found, null, i < 9 ? activeFound : null, where,
					i < 9 ? "hotbar" : "inventory");
		}

		OWNED.clear();
		OWNED.putAll(found);
		EQUIPPED.clear();
		EQUIPPED.addAll(armorFound);
		ACTIVE.clear();
		ACTIVE.addAll(activeFound);

		StringBuilder sig = new StringBuilder();
		for (Map.Entry<AbilityDb.Ability, Integer> e : found.entrySet()) {
			if (sig.length() > 0) {
				sig.append(", ");
			}
			sig.append(e.getKey().name);
			if (e.getValue() > 0) {
				sig.append(" ").append(e.getValue());
			}
			Set<String> locs = where.get(e.getKey());
			if (locs != null && !locs.isEmpty()) {
				sig.append(" (").append(String.join("+", locs)).append(")");
			}
		}
		String s = sig.toString();
		if (!s.equals(lastOwnedSig)) {
			lastOwnedSig = s;
			if (cfg.debug) {
				say(client, "[RuneCD] abilities found in items: " + (s.isEmpty() ? "none" : s));
				logTooltips(player, inv);
			}
		}

		if (cfg.debug && cfg.onlyBound && !found.isEmpty() && BOUND.isEmpty() && !warnedNoBinds) {
			warnedNoBinds = true;
			say(client, "[RuneCD] no binds known yet: open /binds once so the mod can learn which abilities are bound.");
		}
	}

	private static void scanStack(PlayerEntity player, ItemStack stack, int kind, RuneConfig cfg,
	                              Map<AbilityDb.Ability, Integer> found, Set<AbilityDb.Ability> armorFound,
	                              Set<AbilityDb.Ability> activeFound, Map<AbilityDb.Ability, Set<String>> where,
	                              String loc) {
		if (stack == null || stack.isEmpty()) {
			return;
		}
		try {
			String path = Registry.ITEM.getId(stack.getItem()).getPath().toLowerCase(Locale.ROOT);
			List<Text> tooltip = stack.getTooltip(player, TooltipContext.Default.NORMAL);
			for (Text line : tooltip) {
				String text = line.getString().toLowerCase(Locale.ROOT);
				for (AbilityDb.Hit h : AbilityDb.hits(text)) {
					if (cfg.strictItemType && !typeOk(h.ability.item, kind, path)) {
						continue;
					}
					Integer prev = found.get(h.ability);
					if (prev == null || (prev == 0 && h.tier > 0)) {
						found.put(h.ability, h.tier);
					}
					if (armorFound != null) {
						armorFound.add(h.ability);
					}
					if (activeFound != null) {
						activeFound.add(h.ability);
					}
					where.computeIfAbsent(h.ability, k -> new LinkedHashSet<>()).add(loc);
				}
			}
		} catch (Exception ignored) {
			// item with an unusual description: skip it
		}
	}

	private static String pieceOf(String item) {
		if (item == null) {
			return null;
		}
		switch (item) {
			case "Helmet":
				return "helmet";
			case "Chestplate":
				return "chestplate";
			case "Leggings":
				return "leggings";
			case "Boots":
				return "boots";
			default:
				return null;
		}
	}

	/** Is the item the ability is written on the right type? (avoids counting runes that are not applied, or descriptions) */
	private static boolean typeOk(String item, int kind, String path) {
		if (item == null) {
			return true;
		}
		switch (item) {
			case "Helmet":
				return kind == K_HEAD || path.contains("helmet");
			case "Chestplate":
				return kind == K_CHEST || path.contains("chestplate");
			case "Leggings":
				return kind == K_LEGS || path.contains("leggings");
			case "Boots":
				return kind == K_FEET || path.contains("boots");
			case "Sword":
				return path.contains("sword");
			case "Axe":
				return path.endsWith("_axe") || path.equals("axe");
			case "Bow":
				return path.equals("bow");
			case "Crossbow":
				return path.contains("crossbow");
			case "Shovel":
				return path.contains("shovel");
			case "Pickaxe":
				return path.contains("pickaxe");
			case "Hoe":
				return path.endsWith("_hoe") || path.equals("hoe");
			case "Fishing rod":
				return path.contains("fishing_rod");
			default:
				return true; // backpack, relic, full set: custom items, cannot be checked
		}
	}

	private static void logTooltips(PlayerEntity player, PlayerInventory inv) {
		try {
			for (int i = 0; i < inv.armor.size(); i++) {
				logStack("armor " + i, inv.armor.get(i), player);
			}
			for (int i = 0; i < 9 && i < inv.main.size(); i++) {
				logStack("hotbar " + i, inv.main.get(i), player);
			}
		} catch (Exception ignored) {
			// diagnostics only
		}
	}

	private static void logStack(String where, ItemStack stack, PlayerEntity player) {
		if (stack == null || stack.isEmpty()) {
			return;
		}
		StringBuilder sb = new StringBuilder("[RuneCD] item ").append(where).append(": ");
		for (Text t : stack.getTooltip(player, TooltipContext.Default.NORMAL)) {
			sb.append(t.getString()).append(" | ");
		}
		RuneCooldownClient.LOGGER.info(sb.toString());
	}

	// ------------------------------------------------------------------ utilities

	static double parseSeconds(String title, RuneConfig cfg) {
		try {
			Matcher m = MIN_SEC.matcher(title);
			if (m.find()) {
				return Integer.parseInt(m.group(1)) * 60 + Integer.parseInt(m.group(2));
			}
			m = CLOCK.matcher(title);
			if (m.find()) {
				return Integer.parseInt(m.group(1)) * 60 + Integer.parseInt(m.group(2));
			}
			m = cfg.timePattern().matcher(title);
			if (m.find() && m.groupCount() >= 1) {
				return Double.parseDouble(m.group(1).replace(',', '.'));
			}
			m = MIN_ONLY.matcher(title);
			if (m.find()) {
				return Integer.parseInt(m.group(1)) * 60;
			}
		} catch (NumberFormatException ignored) {
			// no readable time
		}
		return -1;
	}

	private static void debugUnknown(MinecraftClient client, String title, float percent) {
		String shape = title.replaceAll("\\d+", "#");
		if (SEEN_UNKNOWN.add(shape)) {
			say(client, "[RuneCD] unrecognized boss bar: \"" + title + "\" (" + Math.round(percent * 100) + "%)");
		}
	}

	private static void debug(String msg) {
		RuneConfig cfg = RuneCooldownClient.config();
		if (cfg != null && cfg.debug) {
			say(MinecraftClient.getInstance(), msg);
		}
	}

	private static void say(MinecraftClient client, String msg) {
		RuneCooldownClient.LOGGER.info(msg);
		if (client != null && client.player != null) {
			client.player.sendMessage(new LiteralText(msg), false);
		}
	}
}
