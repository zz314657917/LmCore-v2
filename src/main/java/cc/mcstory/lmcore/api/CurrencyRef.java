package cc.mcstory.lmcore.api;

public final class CurrencyRef {
    public static final String VAULT = "vault";
    public static final String PLAYER_POINTS = "player_points";
    public static final String PLAYER_CURRENCY = "player_currency";

    private final String provider;
    private final String type;

    private CurrencyRef(String provider, String type) {
        this.provider = normalize(provider);
        this.type = type == null ? "" : type.trim();
    }

    public static CurrencyRef vault() {
        return new CurrencyRef(VAULT, "");
    }

    public static CurrencyRef playerPoints() {
        return new CurrencyRef(PLAYER_POINTS, "");
    }

    public static CurrencyRef playerCurrency(String type) {
        return new CurrencyRef(PLAYER_CURRENCY, type);
    }

    public static CurrencyRef of(String provider, String type) {
        return new CurrencyRef(provider, type);
    }

    public static CurrencyRef parse(String input) {
        if (input == null || input.trim().isEmpty()) {
            return vault();
        }
        String value = input.trim();
        int separator = value.indexOf(':');
        if (separator < 0) {
            String normalized = normalize(value);
            if ("points".equals(normalized) || "playerpoints".equals(normalized)) {
                return playerPoints();
            }
            if ("money".equals(normalized) || "economy".equals(normalized)) {
                return vault();
            }
            return new CurrencyRef(normalized, "");
        }
        return new CurrencyRef(value.substring(0, separator), value.substring(separator + 1));
    }

    public String getProvider() {
        return provider;
    }

    public String getType() {
        return type;
    }

    public String key() {
        return type.isEmpty() ? provider : provider + ":" + type;
    }

    @Override
    public String toString() {
        return key();
    }

    private static String normalize(String value) {
        String normalized = value == null ? "" : value.trim().toLowerCase().replace('-', '_');
        if ("playerpoints".equals(normalized)) {
            return PLAYER_POINTS;
        }
        if ("playercurrency".equals(normalized)) {
            return PLAYER_CURRENCY;
        }
        return normalized;
    }
}
