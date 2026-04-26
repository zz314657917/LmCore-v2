package cc.mcstory.lmcore.internal;

import cc.mcstory.lmcore.api.DatabaseRegistryService;

import java.util.ArrayList;
import java.util.List;

public final class DatabaseStatusFormatter {
    private static final String DEFAULT_PROFILE = "default";

    private DatabaseStatusFormatter() {
    }

    public static List<String> lines(DatabaseRegistryService databases) {
        List<String> lines = new ArrayList<String>();
        lines.add("默认库: " + databases.database().statusMessage());
        for (String profileName : databases.configuredProfiles()) {
            if (!DEFAULT_PROFILE.equals(profileName)) {
                lines.add("独立库(" + profileName + "): " + databases.database(profileName).statusMessage());
            }
        }
        if (databases.isLegacyConfigDetected()) {
            lines.add("配置兼容: 检测到 legacy 顶层 database.* 回退仍在生效");
        }
        return lines;
    }
}
