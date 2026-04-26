package cc.mcstory.lmcore.api;

import java.util.List;

public interface DiagnosticsService {
    List<String> collect();

    String summary();
}
