package com.packmaster.questgen.format;

import static org.junit.jupiter.api.Assertions.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FtbChapterTest {
    private static final String CHAPTER = """
            {
                id: "0000000000000001"
                title: "Getting Started"
                icon: "minecraft:book"
                custom_mod_field: { enabled: true note: "keep me" }
                quests: [
                    {
                        id: "0000000000000002"
                        title: "Collect iron"
                        tasks: [ { id: "0000000000000003" type: "item" item: "minecraft:iron_ingot" } ]
                        rewards: [ { id: "0000000000000004" type: "xp" xp: 10 } ]
                    }
                ]
            }
            """;

    @Test
    void readsAndWritesChapterWithoutDroppingUnknownFields() {
        FtbChapter chapter = FtbChapter.parse(CHAPTER);
        assertEquals("0000000000000001", chapter.id());
        assertEquals("Getting Started", chapter.title());
        assertEquals(1, chapter.quests().size());

        FtbChapter roundTrip = FtbChapter.parse(chapter.toSnbt());
        assertEquals("keep me", ((Map<?, ?>) roundTripData(roundTrip).get("custom_mod_field")).get("note"));
        assertTrue(roundTrip.validate().isEmpty());
    }

    @Test
    void appendsQuestAndRejectsDuplicateQuestId() {
        FtbChapter chapter = FtbChapter.parse(CHAPTER);
        Map<String, Object> quest = new LinkedHashMap<>();
        quest.put("id", "0000000000000005");
        quest.put("title", "New quest");
        chapter.appendQuest(quest);
        assertEquals(2, chapter.quests().size());
        assertThrows(IllegalArgumentException.class, () -> chapter.appendQuest(quest));
    }

    @Test
    void validationFindsDuplicateIdsAcrossQuestTaskAndReward() {
        String duplicate = CHAPTER.replace("0000000000000004", "0000000000000003");
        List<String> problems = FtbChapter.parse(duplicate).validate();
        assertTrue(problems.stream().anyMatch(p -> p.contains("Duplicate id")));
    }

    private static Map<String, Object> roundTripData(FtbChapter chapter) {
        Object parsed = com.packmaster.questgen.format.snbt.Snbt.parse(chapter.toSnbt());
        return (Map<String, Object>) parsed;
    }
}
