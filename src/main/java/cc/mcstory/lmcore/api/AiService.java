package cc.mcstory.lmcore.api;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;

public interface AiService {
    boolean isEnabled();

    AiResponse chat(String prompt) throws IOException;

    AiResponse chat(AiRequest request) throws IOException;

    CompletableFuture<AiResponse> chatAsync(String prompt);

    CompletableFuture<AiResponse> chatAsync(AiRequest request);

    String statusMessage();
}
