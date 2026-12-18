package com.packmaster.questgen.layout;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class QuestIdAllocatorTest {
    @Test
    void producesDeterministicSixteenDigitSignedSafeIds() {
        String first = new QuestIdAllocator(new HashSet<>()).allocate("chapter|minecraft:iron_ingot|0|q");
        String second = new QuestIdAllocator(new HashSet<>()).allocate("chapter|minecraft:iron_ingot|0|q");
        assertEquals(first, second);
        assertTrue(first.matches("[0-7][0-9A-F]{15}"));
    }

    @Test
    void resolvesCollisionsWithoutReusingAnExistingId() {
        Set<String> taken = new HashSet<>();
        String first = new QuestIdAllocator(taken).allocate("stable-seed");
        String second = new QuestIdAllocator(taken).allocate("stable-seed");
        assertNotEquals(first, second);
        assertEquals(2, taken.size());
        assertTrue(taken.contains(first));
        assertTrue(taken.contains(second));
    }
}
