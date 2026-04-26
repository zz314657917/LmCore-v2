package cc.mcstory.lmcore.internal.database;

import java.util.Collections;
import java.util.List;

public final class DatabaseReloadResult {
    private final boolean success;
    private final List<String> messages;

    public DatabaseReloadResult(boolean success, List<String> messages) {
        this.success = success;
        this.messages = messages == null ? Collections.<String>emptyList() : Collections.unmodifiableList(messages);
    }

    public boolean isSuccess() {
        return success;
    }

    public List<String> getMessages() {
        return messages;
    }
}
