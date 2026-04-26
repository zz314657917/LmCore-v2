package cc.mcstory.lmcore.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class ReloadResult {
    private final boolean success;
    private final List<String> messages;

    private ReloadResult(boolean success, List<String> messages) {
        this.success = success;
        this.messages = Collections.unmodifiableList(new ArrayList<String>(messages));
    }

    public static ReloadResult success(List<String> messages) {
        return new ReloadResult(true, messages);
    }

    public static ReloadResult failure(List<String> messages) {
        return new ReloadResult(false, messages);
    }

    public boolean isSuccess() {
        return success;
    }

    public List<String> getMessages() {
        return messages;
    }
}
