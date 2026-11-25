package tn.fss.ferforge.common.json;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Fingerprints and signatures are computed over these bytes, so they must never vary. */
class CanonicalJsonTest {

    @Test
    void keysAreSortedAndThereIsNoWhitespace() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("b", 2);
        map.put("a", "x");
        map.put("c", List.of(true, false));
        assertEquals("{\"a\":\"x\",\"b\":2,\"c\":[true,false]}", CanonicalJson.write(map));
    }

    @Test
    void insertionOrderDoesNotChangeTheBytes() {
        Map<String, Object> one = new LinkedHashMap<>();
        one.put("roundId", "R1");
        one.put("tenths", 75);
        Map<String, Object> two = new LinkedHashMap<>();
        two.put("tenths", 75);
        two.put("roundId", "R1");
        assertArrayEquals(CanonicalJson.bytes(one), CanonicalJson.bytes(two));
    }

    @Test
    void nestedMapsAreSortedToo() {
        Map<String, Object> inner = new LinkedHashMap<>();
        inner.put("z", 1);
        inner.put("y", 2);
        assertEquals("{\"outer\":{\"y\":2,\"z\":1}}", CanonicalJson.write(Map.of("outer", inner)));
    }

    @Test
    void textIsUtf8() {
        byte[] bytes = CanonicalJson.bytes(Map.of("name", "Fer forgé"));
        assertEquals("{\"name\":\"Fer forgé\"}", new String(bytes, StandardCharsets.UTF_8));
    }

    @Test
    void readingGivesBackTheSameValues() {
        Map<String, Object> back = CanonicalJson.read("{\"a\":1,\"b\":[\"x\"]}");
        assertEquals(1, ((Number) back.get("a")).intValue());
        assertEquals(List.of("x"), back.get("b"));
    }
}
