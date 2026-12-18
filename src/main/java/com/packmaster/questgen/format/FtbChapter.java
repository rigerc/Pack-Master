package com.packmaster.questgen.format;

import com.packmaster.questgen.format.snbt.Snbt;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Loss-preserving view of one FTB Quests chapter SNBT file.
 *
 * <p>Unknown chapter, quest, task and reward fields are retained in the
 * underlying ordered compounds. This is intentional: FTB and individual mods
 * add fields that a generator may not understand but must not discard.</p>
 */
public final class FtbChapter {
    private final Map<String, Object> root;

    private FtbChapter(Map<String, Object> root) {
        this.root = root;
    }

    public static FtbChapter parse(String snbt) {
        Object parsed = Snbt.parse(snbt);
        if (!(parsed instanceof Map<?, ?> compound)) {
            throw new IllegalArgumentException("FTB chapter root must be a compound");
        }
        return new FtbChapter(stringKeyedCopy(compound, "chapter"));
    }

    public String toSnbt() {
        return Snbt.write(root);
    }

    public String id() {
        return stringField(root, "id");
    }

    public String title() {
        return stringField(root, "title");
    }

    /** Returns an immutable snapshot of the chapter's quest compounds. */
    public List<Map<String, Object>> quests() {
        Object value = root.get("quests");
        if (value == null) return List.of();
        if (!(value instanceof List<?> list)) {
            throw new IllegalStateException("Chapter 'quests' field must be a list");
        }
        List<Map<String, Object>> result = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            if (!(list.get(i) instanceof Map<?, ?> compound)) {
                throw new IllegalStateException("Quest at index " + i + " must be a compound");
            }
            result.add(Collections.unmodifiableMap(stringKeyedCopy(compound, "quest")));
        }
        return List.copyOf(result);
    }

    /**
     * Adds a quest without changing existing quest compounds or their order.
     * The caller remains responsible for allocating globally unique IDs.
     */
    public void appendQuest(Map<String, Object> quest) {
        Objects.requireNonNull(quest, "quest");
        String questId = stringField(quest, "id");
        if (questId == null || questId.isBlank()) {
            throw new IllegalArgumentException("Quest must have a non-empty string id");
        }
        for (Map<String, Object> existing : quests()) {
            if (questId.equals(existing.get("id"))) {
                throw new IllegalArgumentException("Duplicate quest id: " + questId);
            }
        }
        Object value = root.computeIfAbsent("quests", ignored -> new ArrayList<>());
        if (!(value instanceof List<?>)) {
            throw new IllegalStateException("Chapter 'quests' field must be a list");
        }
        @SuppressWarnings("unchecked")
        List<Object> mutable = (List<Object>) value;
        mutable.add(new LinkedHashMap<>(quest));
    }

    /** Structural checks that do not require access to other chapter files. */
    public List<String> validate() {
        List<String> problems = new ArrayList<>();
        requireId(root, "chapter", problems);
        Object title = root.get("title");
        if (!(title instanceof String text) || text.isBlank()) {
            problems.add("Chapter title is missing or is not a string");
        }

        Object questValue = root.get("quests");
        if (questValue == null) return List.copyOf(problems);
        if (!(questValue instanceof List<?> list)) {
            problems.add("Chapter 'quests' field must be a list");
            return List.copyOf(problems);
        }

        Map<String, String> seen = new LinkedHashMap<>();
        for (int i = 0; i < list.size(); i++) {
            if (!(list.get(i) instanceof Map<?, ?> quest)) {
                problems.add("Quest at index " + i + " must be a compound");
                continue;
            }
            String questId = requireId(quest, "quest[" + i + "]", problems);
            remember(seen, questId, "quest[" + i + "]", problems);
            validateChildren(quest.get("tasks"), "tasks", i, seen, problems);
            validateChildren(quest.get("rewards"), "rewards", i, seen, problems);
        }
        return List.copyOf(problems);
    }

    private static void validateChildren(Object value, String field, int questIndex,
                                         Map<String, String> seen, List<String> problems) {
        if (value == null) return;
        if (!(value instanceof List<?> children)) {
            problems.add("Quest at index " + questIndex + " field '" + field + "' must be a list");
            return;
        }
        for (int i = 0; i < children.size(); i++) {
            if (!(children.get(i) instanceof Map<?, ?> child)) {
                problems.add("Quest at index " + questIndex + " " + field
                        + "[" + i + "] must be a compound");
                continue;
            }
            String id = requireId(child, "quest[" + questIndex + "]." + field + "[" + i + "]", problems);
            remember(seen, id, "quest[" + questIndex + "]." + field + "[" + i + "]", problems);
        }
    }

    private static String requireId(Map<?, ?> compound, String location, List<String> problems) {
        Object value = compound.get("id");
        if (!(value instanceof String id) || !id.matches("[0-9A-Fa-f]{16}")) {
            problems.add(location + " must have a 16-digit hexadecimal string id");
            return null;
        }
        return id;
    }

    private static void remember(Map<String, String> seen, String id, String location,
                                 List<String> problems) {
        if (id == null) return;
        String previous = seen.putIfAbsent(id, location);
        if (previous != null) {
            problems.add("Duplicate id " + id + " at " + location + " (first seen at " + previous + ")");
        }
    }

    private static String stringField(Map<?, ?> map, String field) {
        Object value = map.get(field);
        return value instanceof String text ? text : null;
    }

    private static Map<String, Object> stringKeyedCopy(Map<?, ?> source, String description) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw new IllegalArgumentException(description + " compound keys must be strings");
            }
            result.put(key, entry.getValue());
        }
        return result;
    }
}
