package tn.fss.ferforge.server.ai;

/**
 * A language model, as the server sees it (design F14): one kind of call, text in and text out.
 * Production uses Gemini through Google's Gen AI SDK; tests use a stand-in. Only {@link MeteredModel}
 * may hold a real one, so no call goes around the caps (F15).
 */
public interface ModelClient {

    /** What is asked: the model, the fixed instructions, the text, and the most output allowed. */
    record Prompt(String model, String system, String text, int maxOutputTokens) {}

    /** The answer and the tokens the provider reported for it. */
    record Reply(String text, long inputTokens, long outputTokens) {}

    Reply generate(Prompt prompt) throws Exception;
}
