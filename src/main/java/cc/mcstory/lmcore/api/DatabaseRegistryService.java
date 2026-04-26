package cc.mcstory.lmcore.api;

import java.util.List;

public interface DatabaseRegistryService {
    DatabaseService database();

    DatabaseService database(String profileName);

    List<String> configuredProfiles();

    boolean isLegacyConfigDetected();
}
