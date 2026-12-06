package tn.fss.ferforge.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** Threat model T54: one line is read with a byte limit, whole and in valid UTF-8, or not at all. */
class LineReaderTest {

    private static InputStream in(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void readsOneLineAtATime() throws IOException {
        InputStream in = in("{\"op\":\"ping\"}\nsecond\r\n");
        assertEquals("{\"op\":\"ping\"}", LineReader.read(in, 100));
        assertEquals("second", LineReader.read(in, 100), "a carriage return before the line end is dropped");
        assertNull(LineReader.read(in, 100), "the end of the stream");
    }

    @Test
    void aLineCutBeforeItsEndIsNotALine() throws IOException {
        assertNull(LineReader.read(in("{\"op\":\"pi"), 100));
    }

    @Test
    void theLimitCountsBytesAndHoldsAtItsValue() throws IOException {
        assertEquals("12345", LineReader.read(in("12345\n"), 5));
        assertThrows(LineReader.TooLong.class, () -> LineReader.read(in("123456\n"), 5));
        assertThrows(LineReader.TooLong.class, () -> LineReader.read(in("123456"), 5), "even without a line end");
        // "é" is two bytes in UTF-8: three of them are six bytes
        assertThrows(LineReader.TooLong.class, () -> LineReader.read(in("ééé\n"), 5));
        assertEquals("éé", LineReader.read(in("éé\n"), 5));
    }

    @Test
    void invalidUtf8IsRefused() {
        byte[] bad = {'{', (byte) 0xC3, (byte) 0x28, '}', '\n'};
        assertThrows(IOException.class, () -> LineReader.read(new ByteArrayInputStream(bad), 100));
    }

    @Test
    void aZeroByteIsNotTheEndOfTheStream() throws IOException {
        assertEquals("a\0b", LineReader.read(in("a\0b\n"), 5));
    }

    @Test
    void anEmptyLineIsAnEmptyString() throws IOException {
        assertEquals("", LineReader.read(in("\n"), 5));
    }
}
