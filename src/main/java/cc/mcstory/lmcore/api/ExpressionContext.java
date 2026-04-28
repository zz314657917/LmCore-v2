package cc.mcstory.lmcore.api;

import org.bukkit.entity.Player;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public final class ExpressionContext {
    private static final ExpressionContext EMPTY = builder().build();

    private final Player player;
    private final UUID playerId;
    private final Map<String, String> values;
    private final int depth;

    private ExpressionContext(Player player, UUID playerId, Map<String, String> values, int depth) {
        this.player = player;
        this.playerId = playerId == null && player != null ? player.getUniqueId() : playerId;
        this.values = values == null
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, String>(values));
        this.depth = Math.max(0, depth);
    }

    public static ExpressionContext empty() {
        return EMPTY;
    }

    public static ExpressionContext forPlayer(Player player) {
        return builder().player(player).build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public Player getPlayer() {
        return player;
    }

    public UUID getPlayerId() {
        return playerId;
    }

    public String getValue(String key) {
        if (key == null) {
            return null;
        }
        return values.get(normalize(key));
    }

    public Map<String, String> getValues() {
        return values;
    }

    public int getDepth() {
        return depth;
    }

    public ExpressionContext child() {
        return new ExpressionContext(player, playerId, values, depth + 1);
    }

    private static String normalize(String key) {
        return key == null ? "" : key.trim().toLowerCase().replace('-', '_');
    }

    public static final class Builder {
        private Player player;
        private UUID playerId;
        private final Map<String, String> values = new LinkedHashMap<String, String>();
        private int depth;

        public Builder player(Player player) {
            this.player = player;
            if (player != null) {
                this.playerId = player.getUniqueId();
            }
            return this;
        }

        public Builder playerId(UUID playerId) {
            this.playerId = playerId;
            return this;
        }

        public Builder value(String key, Object value) {
            if (key != null && value != null) {
                values.put(normalize(key), String.valueOf(value));
            }
            return this;
        }

        public Builder values(Map<String, ?> values) {
            if (values != null) {
                for (Map.Entry<String, ?> entry : values.entrySet()) {
                    value(entry.getKey(), entry.getValue());
                }
            }
            return this;
        }

        public Builder depth(int depth) {
            this.depth = depth;
            return this;
        }

        public ExpressionContext build() {
            return new ExpressionContext(player, playerId, values, depth);
        }
    }
}
