package cc.mcstory.lmcore.internal;

import cc.mcstory.lmcore.api.ReloadResult;

public interface CoreLifecycle {
    ReloadResult reload();

    void shutdown();
}
