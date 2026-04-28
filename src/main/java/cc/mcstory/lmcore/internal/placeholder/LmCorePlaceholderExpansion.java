package cc.mcstory.lmcore.internal.placeholder;

import cc.mcstory.lmcore.api.PlaceholderService;
import cc.mcstory.lmcore.api.ServerIdentityService;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Method;

public final class LmCorePlaceholderExpansion extends PlaceholderExpansion {
    private final JavaPlugin plugin;
    private final PlaceholderService placeholderService;
    private final ServerIdentityService serverIdentity;

    public LmCorePlaceholderExpansion(JavaPlugin plugin,
                                      PlaceholderService placeholderService,
                                      ServerIdentityService serverIdentity) {
        this.plugin = plugin;
        this.placeholderService = placeholderService;
        this.serverIdentity = serverIdentity;
    }

    @Override
    public String getIdentifier() {
        return "lmcore";
    }

    @Override
    public String getAuthor() {
        String authors = plugin.getDescription().getAuthors().toString();
        return authors.length() == 0 ? "LmCore" : authors;
    }

    @Override
    public String getVersion() {
        return plugin.getDescription().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    public void unregisterCompat() {
        try {
            Method unregister = PlaceholderExpansion.class.getMethod("unregister");
            unregister.invoke(this);
        } catch (NoSuchMethodException ignored) {
            plugin.getLogger().fine("PlaceholderAPI does not expose PlaceholderExpansion.unregister(); skipping explicit unregister.");
        } catch (Exception exception) {
            plugin.getLogger().warning("LmCore PlaceholderAPI expansion unregister failed: " + rootMessage(exception));
        }
    }

    @Override
    public String onPlaceholderRequest(Player player, String params) {
        if (!placeholderService.isAvailable() || params == null) {
            return null;
        }

        String key = params.trim().toLowerCase();
        if ("server_id".equals(key) || "serverid".equals(key)) {
            return serverIdentity.serverId();
        }
        if ("server_group".equals(key) || "servergroup".equals(key)) {
            return serverIdentity.serverGroup();
        }
        if ("server_display_name".equals(key) || "serverdisplayname".equals(key)) {
            return serverIdentity.serverDisplayName();
        }
        if ("server_status".equals(key) || "serverstatus".equals(key)) {
            return serverIdentity.statusMessage();
        }
        return null;
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }
}
