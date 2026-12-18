package com.packmaster.questgen.catalog;

import com.packmaster.questgen.evidence.EvidenceIndex;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Evidence-backed item identity, display-name and obtainability rules.
 *
 * <p>A live registry snapshot is authoritative when supplied. Otherwise the
 * catalog falls back to JAR evidence, while keeping blockstate-only IDs out
 * of the holdable item pool.</p>
 */
public final class ItemCatalog {
    private static final Pattern FORMATTING = Pattern.compile("[§&][0-9a-fk-orA-FK-OR]");
    private static final Pattern BAD_NAME = Pattern.compile("[%{}$|\\n\\t]");
    private static final Pattern JUNK_HEAD = Pattern.compile(
            "^(?:example|debug|dev|test|dummy|placeholder|icon|jei|missing|wip|todo|unused)(?:_|$)");
    private static final Pattern JUNK_TAIL = Pattern.compile(
            "(?:^|_)(?:example|debug|test|dummy|placeholder|icon|unused|wip|todo)(?:_\\d+)?$");
    private static final Pattern JUNK_ANY = Pattern.compile(
            "(?:^|_)(?:example|placeholder|creative_tab|creativetab)(?:_|$)");
    private static final Set<String> NOT_A_NAME = Set.of(
            "_tooltip", "_desc", "_description", "_info", "_hint", "_lore", "_text",
            "_effect", "_message", "_subtitle", "_note", "_usage", "_separator");
    private static final Map<String, String> ACRONYMS = acronyms();

    private final EvidenceIndex evidence;
    private final Set<String> liveRegistry;
    private final Set<String> extraItems;
    private final List<Pattern> skipPatterns;

    public ItemCatalog(EvidenceIndex evidence, Set<String> liveRegistry,
                       Set<String> extraItems, List<String> skipItemGlobs) {
        this.evidence = Objects.requireNonNull(evidence, "evidence");
        this.liveRegistry = liveRegistry == null ? null : Set.copyOf(liveRegistry);
        this.extraItems = Set.copyOf(extraItems);
        this.skipPatterns = skipItemGlobs.stream().map(ItemCatalog::globPattern).toList();
    }

    /** Returns the IDs considered registered, optionally excluding non-holdable blocks. */
    public Set<String> registeredItems(boolean holdableOnly) {
        Set<String> ids;
        if (liveRegistry != null) {
            ids = new LinkedHashSet<>(liveRegistry);
        } else {
            ids = new LinkedHashSet<>(holdableOnly ? evidence.holdable() : evidence.hard());
        }
        ids.addAll(extraItems);
        return Collections.unmodifiableSet(ids);
    }

    public boolean isRegistered(String itemId) {
        return registeredItems(false).contains(itemId);
    }

    public boolean obtainable(String itemId) {
        Objects.requireNonNull(itemId, "itemId");
        for (Pattern skip : skipPatterns) {
            if (skip.matcher(itemId).matches()) return false;
        }
        String path = pathOf(itemId);
        if (!isJunk(path)) return true;
        return evidence.result().contains(itemId)
                || evidence.loot().contains(itemId)
                || evidence.advance().contains(itemId);
    }

    public Set<String> unobtainable(Set<String> itemIds) {
        Set<String> result = new LinkedHashSet<>();
        for (String id : itemIds) if (!obtainable(id)) result.add(id);
        return Collections.unmodifiableSet(result);
    }

    public String displayName(String itemId) {
        String path = pathOf(itemId);
        if (NOT_A_NAME.stream().noneMatch(path::endsWith)) {
            String localized = evidence.lang().get(itemId);
            if (localized != null) {
                String cleaned = FORMATTING.matcher(localized).replaceAll("").strip();
                if (isName(cleaned)) return cleaned;
            }
        }
        return pretty(itemId);
    }

    public Map<String, String> displayNames(Set<String> itemIds) {
        Map<String, String> result = new LinkedHashMap<>();
        itemIds.stream().sorted().forEach(id -> result.put(id, displayName(id)));
        return Collections.unmodifiableMap(result);
    }

    public static boolean isName(String value) {
        if (value == null || value.isEmpty() || BAD_NAME.matcher(value).find()) return false;
        if (value.length() > 56 || value.strip().split("\\s+").length > 7) return false;
        char last = value.charAt(value.length() - 1);
        if (".!?,:;".indexOf(last) >= 0) return false;
        char first = value.charAt(0);
        return Character.isUpperCase(first) || Character.isDigit(first);
    }

    public static String pretty(String itemId) {
        String path = pathOf(itemId).replace('/', ' ').replace('_', ' ');
        String[] words = path.split("\\s+");
        List<String> formatted = new ArrayList<>(words.length);
        for (String word : words) {
            String lower = word.toLowerCase(Locale.ROOT);
            String acronym = ACRONYMS.get(lower);
            if (acronym != null) {
                formatted.add(acronym);
            } else if (word.isEmpty()) {
                formatted.add(word);
            } else {
                formatted.add(word.substring(0, 1).toUpperCase(Locale.ROOT)
                        + word.substring(1).toLowerCase(Locale.ROOT));
            }
        }
        return String.join(" ", formatted);
    }

    private static boolean isJunk(String path) {
        return JUNK_HEAD.matcher(path).find()
                || JUNK_TAIL.matcher(path).find()
                || JUNK_ANY.matcher(path).find();
    }

    private static String pathOf(String itemId) {
        int colon = itemId.indexOf(':');
        return colon >= 0 ? itemId.substring(colon + 1) : itemId;
    }

    private static Pattern globPattern(String glob) {
        Objects.requireNonNull(glob, "skip item glob");
        StringBuilder regex = new StringBuilder("^");
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            if (c == '*') regex.append(".*");
            else if (c == '?') regex.append('.');
            else regex.append(Pattern.quote(String.valueOf(c)));
        }
        return Pattern.compile(regex.append('$').toString());
    }

    private static Map<String, String> acronyms() {
        Map<String, String> result = new LinkedHashMap<>();
        result.put("ae", "AE");
        result.put("ae2", "AE2");
        result.put("rf", "RF");
        result.put("fe", "FE");
        result.put("tnt", "TNT");
        result.put("hv", "HV");
        result.put("mv", "MV");
        result.put("lv", "LV");
        result.put("ev", "EV");
        result.put("iv", "IV");
        result.put("ii", "II");
        result.put("iii", "III");
        result.put("iv2", "IV");
        result.put("snt", "SNT");
        result.put("xp", "XP");
        result.put("aiot", "AIOT");
        result.put("gui", "GUI");
        result.put("id", "ID");
        result.put("np", "NP");
        return Collections.unmodifiableMap(result);
    }
}
