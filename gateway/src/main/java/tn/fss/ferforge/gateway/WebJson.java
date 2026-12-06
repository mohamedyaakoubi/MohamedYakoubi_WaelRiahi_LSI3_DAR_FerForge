package tn.fss.ferforge.gateway;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.util.Map;
import tn.fss.ferforge.common.json.CanonicalJson;

/**
 * Reads the JSON that browsers send, with limits (threat model T67): at most 64 KiB, nesting at
 * most 6 deep, no text over 8,000 characters, no number over 15 digits, no key given twice, nothing
 * after the object. The result is plain maps, lists, strings, numbers and booleans, never an object
 * the sender chooses. Answers are written as canonical JSON, the same form the record uses.
 */
final class WebJson {

    static final int MAX_BODY_BYTES = 64 * 1024;
    static final int MAX_DEPTH = 6;
    static final int MAX_STRING = 8_000;
    static final int MAX_NUMBER_DIGITS = 15;

    private static final ObjectMapper READER = JsonMapper.builder()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    static {
        READER.getFactory().setStreamReadConstraints(StreamReadConstraints.builder()
                .maxNestingDepth(MAX_DEPTH)
                .maxStringLength(MAX_STRING)
                .maxNumberLength(MAX_NUMBER_DIGITS)
                .maxDocumentLength(MAX_BODY_BYTES)
                .build());
    }

    private WebJson() {}

    /** The object in {@code body}, or an IllegalArgumentException with a short reason. */
    static Map<String, Object> read(byte[] body) {
        if (body == null || body.length == 0) {
            throw new IllegalArgumentException("the request has no body");
        }
        if (body.length > MAX_BODY_BYTES) {
            throw new IllegalArgumentException("the request is too large");
        }
        try {
            Map<String, Object> map = READER.readValue(body, new TypeReference<>() {});
            if (map == null) {
                throw new IllegalArgumentException("the body is not a JSON object");
            }
            return map;
        } catch (IOException e) {
            // never echo the parser's message: it may quote the sender's text
            throw new IllegalArgumentException("the body is not valid JSON within the limits");
        }
    }

    static String write(Object value) {
        return CanonicalJson.write(value);
    }
}
