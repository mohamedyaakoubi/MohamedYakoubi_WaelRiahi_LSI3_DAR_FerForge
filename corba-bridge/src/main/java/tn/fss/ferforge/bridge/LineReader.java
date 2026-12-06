package tn.fss.ferforge.bridge;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * Reads one line with a byte limit (threat model T54). {@code BufferedReader.readLine} has no limit:
 * an endless line would fill the memory.
 */
public final class LineReader {

    /** More bytes than allowed came before the end of the line. */
    public static final class TooLong extends IOException {
        private static final long serialVersionUID = 1L;

        TooLong() {
            super("line too long");
        }
    }

    private LineReader() {}

    /**
     * The next line without its end, or null at the end of the stream. A line cut before its end is
     * not a line: half a request is never run. Give a buffered stream: bytes are read one by one.
     */
    public static String read(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != '\n') {
            if (b < 0) {
                return null;
            }
            if (line.size() == maxBytes) {
                throw new TooLong();
            }
            line.write(b);
        }
        String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(line.toByteArray())).toString();
        return text.endsWith("\r") ? text.substring(0, text.length() - 1) : text;
    }
}
