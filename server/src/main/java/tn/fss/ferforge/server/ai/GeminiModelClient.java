package tn.fss.ferforge.server.ai;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.genai.Client;
import com.google.genai.types.Content;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.GenerateContentResponseUsageMetadata;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import com.google.genai.types.Part;
import com.google.genai.types.ThinkingConfig;
import com.google.genai.types.ThinkingLevel;
import java.io.IOException;
import java.time.Duration;

/**
 * Gemini through Google's Gen AI SDK for Java, in the {@code eu} location (design F14). Three
 * defaults of the SDK are overridden, all read in the source of google-genai 2.7.0: it tries a failed
 * call up to 5 times (RetryInterceptor), which would hide several paid calls behind one line of the
 * ledger, so one attempt is asked for; it sets no time limit (ApiClient), so one is set, a long one
 * because the model thinks at its HIGH level; and it counts the thinking apart from the answer,
 * although both are billed as output, so they are added together here.
 */
public final class GeminiModelClient implements ModelClient, AutoCloseable {

    public static final String LOCATION = "eu";

    private final Client client;

    private GeminiModelClient(Client client) {
        this.client = client;
    }

    /** Uses the machine's own short-lived credentials: there is no key file (threat model T75). */
    public static GeminiModelClient onGoogleCloud(String project) throws IOException {
        GoogleCredentials credentials = GoogleCredentials.getApplicationDefault()
                .createScoped("https://www.googleapis.com/auth/cloud-platform");
        return new GeminiModelClient(client(project, credentials, options(Duration.ofSeconds(120)).build()));
    }

    /** For tests: the same client, sent to another address. */
    static GeminiModelClient at(String baseUrl, GoogleCredentials credentials, Duration limit) {
        return new GeminiModelClient(client("test-project", credentials, options(limit).baseUrl(baseUrl).build()));
    }

    private static Client client(String project, GoogleCredentials credentials, HttpOptions options) {
        return Client.builder().enterprise(true).project(project).location(LOCATION).credentials(credentials)
                .httpOptions(options).build();
    }

    private static HttpOptions.Builder options(Duration limit) {
        return HttpOptions.builder()
                .timeout((int) limit.toMillis()) // milliseconds
                .retryOptions(HttpRetryOptions.builder().attempts(1).build());
    }

    @Override
    public Reply generate(Prompt prompt) throws Exception {
        GenerateContentConfig config = GenerateContentConfig.builder()
                .systemInstruction(Content.fromParts(Part.fromText(prompt.system())))
                .maxOutputTokens(prompt.maxOutputTokens())
                .thinkingConfig(ThinkingConfig.builder().thinkingLevel(ThinkingLevel.Known.HIGH))
                .build();
        GenerateContentResponse response = client.models.generateContent(prompt.model(), prompt.text(), config);
        GenerateContentResponseUsageMetadata usage = response.usageMetadata()
                .orElseThrow(() -> new IOException("the model's answer has no token count"));
        // Checked before text(), which throws by itself for some reasons. The error names the reason only: an
        // answer, or a refusal, may repeat the words of an evaluation. A cut answer is no answer either.
        String reason = response.finishReason().toString();
        String text = "STOP".equals(reason) ? response.text() : null;
        if (text == null || text.isBlank()) {
            throw new IOException("the model gave no complete text (" + reason + ")");
        }
        long input = usage.promptTokenCount().orElse(0) + usage.toolUsePromptTokenCount().orElse(0);
        long output = usage.candidatesTokenCount().orElse(0) + usage.thoughtsTokenCount().orElse(0);
        return new Reply(text, input, output);
    }

    @Override
    public void close() {
        client.close();
    }
}
