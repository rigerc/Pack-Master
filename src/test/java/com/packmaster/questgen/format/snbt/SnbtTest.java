package com.packmaster.questgen.format.snbt;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SnbtTest {
    @Test
    void parsesAndWritesNestedFtbData() {
        String input = "{id:42L,title:\"Getting Started\",tasks:[{id:1L,type:\"item\",count:3s}],enabled:1b}";
        Object parsed = Snbt.parse(input);
        assertInstanceOf(Map.class, parsed);
        assertEquals(parsed, Snbt.parse(Snbt.write(parsed)));
    }

    @Test
    void parsesActualFtbWhitespaceSeparatedCompoundsAndLists() {
        String input = """
                {
                    id: 42L
                    title: "Getting Started"
                    theurgy:divination.setting.range: 3.0d
                    dependencies: [ "first" "second" ]
                    tasks: [
                        { id: 1L type: "item" count: 3s }
                    ]
                    enabled: true
                }
                """;
        Map<?, ?> parsed = (Map<?, ?>) Snbt.parse(input);
        assertEquals(42L, parsed.get("id"));
        assertEquals(3.0d, parsed.get("theurgy:divination.setting.range"));
        assertEquals(List.of("first", "second"), parsed.get("dependencies"));
        assertEquals(Boolean.TRUE, parsed.get("enabled"));
        assertEquals("item", ((Map<?, ?>) ((List<?>) parsed.get("tasks")).getFirst()).get("type"));
    }

    @Test
    void preservesTypedArraysAndNumericSuffixes() {
        Map<?, ?> parsed = (Map<?, ?>) Snbt.parse("{bytes:[B;1b,-2b],ints:[I;1,2],longs:[L;3L],small:4s}");
        assertArrayEquals(new byte[]{1, -2}, (byte[]) parsed.get("bytes"));
        assertArrayEquals(new int[]{1, 2}, (int[]) parsed.get("ints"));
        assertArrayEquals(new long[]{3}, (long[]) parsed.get("longs"));
        assertEquals((short) 4, parsed.get("small"));
    }

    @Test
    void parsesUnsuffixedDecimalAndExponentNumbers() {
        Map<?, ?> parsed = (Map<?, ?>) Snbt.parse("{ratio:1.25,scale:2e3,explicit:4.5f}");
        assertEquals(1.25d, parsed.get("ratio"));
        assertEquals(2000d, parsed.get("scale"));
        assertEquals(4.5f, parsed.get("explicit"));
    }

    @Test
    void acceptsBareNamespacedKeysAndQuotedStrings() {
        Map<?, ?> parsed = (Map<?, ?>) Snbt.parse("{'quest:id':'mod:item',value:hello}");
        assertEquals("mod:item", parsed.get("quest:id"));
        assertEquals("hello", parsed.get("value"));
    }

    @Test
    void rejectsTrailingAndMalformedInputWithOffset() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> Snbt.parse("{a:1} trailing"));
        assertTrue(error.getMessage().contains("offset"));
    }

    @Test
    void writesListsAndEscapedText() {
        Object value = List.of("line\nbreak", 5L);
        assertEquals(value, Snbt.parse(Snbt.write(value)));
    }
}
