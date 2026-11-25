package tn.fss.ferforge.common.security;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InvalidClassException;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.dto.SampleValue;

/** Threat model T1: only our own value types (and a few JDK value types) may be deserialized. */
class SerialFiltersTest {

    private static byte[] serialize(Object value) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new ObjectOutputStream(bytes)) {
            out.writeObject(value);
        }
        return bytes.toByteArray();
    }

    private static Object readFiltered(byte[] data) throws IOException, ClassNotFoundException {
        try (var in = new ObjectInputStream(new ByteArrayInputStream(data))) {
            in.setObjectInputFilter(SerialFilters.filter());
            return in.readObject();
        }
    }

    @Test
    void ourValueTypesPass() throws Exception {
        var value = new SampleValue("judge-1", 42L, new byte[] {1, 2, 3});
        var back = (SampleValue) readFiltered(serialize(value));
        assertEquals("judge-1", back.name());
        assertEquals(42L, back.number());
        assertArrayEquals(new byte[] {1, 2, 3}, back.data());
    }

    @Test
    void aClassOutsideTheAllowListIsRefused() throws Exception {
        var map = new HashMap<String, String>();
        map.put("k", "v");
        var data = serialize(map);
        assertThrows(InvalidClassException.class, () -> readFiltered(data));
    }

    @Test
    void aClassicGadgetEntryClassIsRefused() throws Exception {
        // javax.management.BadAttributeValueExpException is a well-known entry point of
        // deserialization gadget chains; it must never be read.
        var data = serialize(new javax.management.BadAttributeValueExpException("x"));
        assertThrows(InvalidClassException.class, () -> readFiltered(data));
    }

    @Test
    void aGraphDeeperThanTheLimitIsRefused() throws Exception {
        List<Object> deep = new ArrayList<>();
        List<Object> cursor = deep;
        for (int i = 0; i < SerialFilters.MAX_DEPTH + 5; i++) {
            List<Object> next = new ArrayList<>();
            cursor.add(next);
            cursor = next;
        }
        var data = serialize(deep);
        assertThrows(InvalidClassException.class, () -> readFiltered(data));
    }

    @Test
    void onlyTheExactPatternPassesTheCheck() {
        assertThrows(IllegalStateException.class, () -> SerialFilters.check(null));
        assertThrows(IllegalStateException.class, () -> SerialFilters.check("java.lang.String;!*"));
        SerialFilters.check(SerialFilters.PATTERN); // exactly the pattern: accepted
    }

    @Test
    void aJvmStartedWithThePatternIsLeftAsItIs() {
        List<ObjectInputFilter> installed = new ArrayList<>();
        SerialFilters.install(SerialFilters.PATTERN, null, installed::add);
        assertTrue(installed.isEmpty());
    }

    @Test
    void aJvmStartedWithAnotherFilterRefusesToStart() {
        List<ObjectInputFilter> installed = new ArrayList<>();
        assertThrows(IllegalStateException.class, () -> SerialFilters.install("java.lang.String;!*", null, installed::add));
        assertTrue(installed.isEmpty());
    }

    @Test
    void aJvmStartedWithoutAFilterGetsTheAllowList() throws Exception {
        List<ObjectInputFilter> installed = new ArrayList<>();
        SerialFilters.install(null, null, installed::add);
        assertEquals(1, installed.size());
        var map = new HashMap<String, String>();
        map.put("k", "v");
        try (var in = new ObjectInputStream(new ByteArrayInputStream(serialize(map)))) {
            in.setObjectInputFilter(installed.get(0));
            assertThrows(InvalidClassException.class, in::readObject);
        }
    }

    @Test
    void aFilterAlreadyInstalledIsNotReplaced() {
        List<ObjectInputFilter> installed = new ArrayList<>();
        SerialFilters.install(null, SerialFilters.filter(), installed::add);
        assertTrue(installed.isEmpty());
    }

    @Test
    void thePatternEndsByRefusingEverythingElse() {
        assertTrue(SerialFilters.PATTERN.endsWith(";!*"), "the allow-list must end with !*");
    }
}
