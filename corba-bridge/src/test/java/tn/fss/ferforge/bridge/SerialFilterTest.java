package tn.fss.ferforge.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InvalidClassException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.HashMap;
import org.junit.jupiter.api.Test;

/** Threat model T53: the bridge never reads Java serialization, so its JVM refuses all of it. */
class SerialFilterTest {

    @Test
    void theJvmRefusesEverySerializedObject() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(new HashMap<String, String>());
        }
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            assertThrows(InvalidClassException.class, in::readObject);
        }
    }

    @Test
    void theBridgeRefusesToStartWithoutTheFilter() {
        assertEquals("!*", System.getProperty("jdk.serialFilter"));
        BridgeMain.requireSerialFilter("!*");
        assertEquals("start the bridge with -Djdk.serialFilter=!* (it never reads Java serialization)",
                assertThrows(IllegalStateException.class, () -> BridgeMain.requireSerialFilter(null)).getMessage());
        assertThrows(IllegalStateException.class, () -> BridgeMain.requireSerialFilter("java.util.*;!*"));
    }
}
