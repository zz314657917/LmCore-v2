package cc.mcstory.lmcore.internal.runtime;

import cc.mcstory.lmcore.api.CurrencyRef;
import cc.mcstory.lmcore.api.EconomyService;
import cc.mcstory.lmcore.api.ExpressionContext;
import cc.mcstory.lmcore.api.ExpressionResult;
import cc.mcstory.lmcore.api.ExpressionService;
import cc.mcstory.lmcore.api.PlaceholderService;
import cc.mcstory.lmcore.api.ValueProvider;
import cc.mcstory.lmcore.internal.economy.EconomyAmounts;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

public final class DefaultExpressionService implements ExpressionService {
    private final EconomyService economy;
    private final PlaceholderService placeholders;
    private final Random random;
    private final Map<String, ValueProvider> providers = new LinkedHashMap<String, ValueProvider>();
    private volatile boolean enabled = true;
    private volatile int maxDepth = 8;
    private volatile int maxTextLength = 4096;

    public DefaultExpressionService(EconomyService economy, PlaceholderService placeholders) {
        this(economy, placeholders, new Random());
    }

    DefaultExpressionService(EconomyService economy, PlaceholderService placeholders, Random random) {
        this.economy = economy;
        this.placeholders = placeholders;
        this.random = random == null ? new Random() : random;
        registerBuiltIns();
    }

    public void reload(FileConfiguration config) {
        if (config == null) {
            configure(true, 8, 4096);
            return;
        }
        configure(
                config.getBoolean("runtime.enabled", true),
                config.getInt("runtime.expression.max-depth", 8),
                config.getInt("runtime.expression.max-text-length", 4096)
        );
    }

    void configure(boolean enabled, int maxDepth, int maxTextLength) {
        this.enabled = enabled;
        this.maxDepth = Math.max(0, maxDepth);
        this.maxTextLength = Math.max(1, maxTextLength);
    }

    @Override
    public ExpressionResult evaluate(ExpressionContext context, String expression) {
        ExpressionContext current = context == null ? ExpressionContext.empty() : context;
        String original = expression == null ? "" : expression;
        if (!enabled) {
            return ExpressionResult.failure(original, "runtime is disabled");
        }
        if (original.length() > maxTextLength) {
            return ExpressionResult.failure(original, "expression is too long");
        }
        if (current.getDepth() > maxDepth) {
            return ExpressionResult.failure(original, "max depth exceeded");
        }
        String body = unwrap(original.trim());
        if (body.length() == 0) {
            return ExpressionResult.failure(original, "expression is empty");
        }
        int split = body.indexOf(':');
        if (split < 0) {
            String value = current.getValue(body);
            return value == null
                    ? ExpressionResult.failure(original, "unknown expression: " + body)
                    : ExpressionResult.success(original, value);
        }
        String name = normalize(body.substring(0, split));
        String raw = body.substring(split + 1);
        ValueProvider provider = providers.get(name);
        if (provider == null) {
            return ExpressionResult.failure(original, "unknown expression provider: " + name);
        }
        try {
            ExpressionResult result = provider.resolve(current, raw);
            if (result == null) {
                return ExpressionResult.failure(original, "expression provider returned null: " + name);
            }
            return result.isSuccess()
                    ? ExpressionResult.success(original, result.getValue())
                    : ExpressionResult.failure(original, result.getMessage());
        } catch (Exception exception) {
            return ExpressionResult.failure(original, rootMessage(exception));
        }
    }

    @Override
    public ExpressionResult render(ExpressionContext context, String text) {
        ExpressionContext current = context == null ? ExpressionContext.empty() : context;
        String original = text == null ? "" : text;
        if (!enabled) {
            return ExpressionResult.failure(original, "runtime is disabled");
        }
        if (original.length() > maxTextLength) {
            return ExpressionResult.failure(original, "text is too long");
        }
        if (current.getDepth() > maxDepth) {
            return ExpressionResult.failure(original, "max depth exceeded");
        }
        StringBuilder output = new StringBuilder();
        int index = 0;
        while (index < original.length()) {
            char currentChar = original.charAt(index);
            if (currentChar != '{') {
                output.append(currentChar);
                index++;
                continue;
            }
            int end = findClosingBrace(original, index);
            if (end < 0) {
                return ExpressionResult.failure(original, "missing closing brace");
            }
            String expression = original.substring(index, end + 1);
            ExpressionResult result = evaluate(current.child(), expression);
            if (!result.isSuccess()) {
                return ExpressionResult.failure(original, result.getMessage());
            }
            output.append(result.getValue());
            index = end + 1;
        }
        return ExpressionResult.success(original, output.toString());
    }

    @Override
    public void registerProvider(ValueProvider provider) {
        if (provider == null || provider.name() == null || provider.name().trim().isEmpty()) {
            throw new IllegalArgumentException("provider name is empty");
        }
        providers.put(normalize(provider.name()), provider);
    }

    @Override
    public boolean unregisterProvider(String name) {
        return providers.remove(normalize(name)) != null;
    }

    @Override
    public String statusMessage() {
        return enabled
                ? "enabled, providers=" + providers.keySet() + ", max-depth=" + maxDepth + ", max-text-length=" + maxTextLength
                : "disabled by config";
    }

    private void registerBuiltIns() {
        registerProvider(new ValueProvider() {
            @Override
            public String name() {
                return "formula";
            }

            @Override
            public ExpressionResult resolve(ExpressionContext context, String rawInput) {
                ExpressionResult rendered = renderNested(context, rawInput);
                if (!rendered.isSuccess()) {
                    return rendered;
                }
                double value = new FormulaParser(rendered.getValue(), context).parse();
                return ExpressionResult.success("formula:" + rawInput, formatNumber(value));
            }
        });
        registerProvider(new ValueProvider() {
            @Override
            public String name() {
                return "min";
            }

            @Override
            public ExpressionResult resolve(ExpressionContext context, String rawInput) {
                List<String> args = splitArgs(renderNestedOrRaw(context, rawInput));
                if (args.isEmpty()) {
                    return ExpressionResult.failure("min:" + rawInput, "min requires at least one value");
                }
                double value = parseDouble(args.get(0), "min value");
                for (int i = 1; i < args.size(); i++) {
                    value = Math.min(value, parseDouble(args.get(i), "min value"));
                }
                return ExpressionResult.success("min:" + rawInput, formatNumber(value));
            }
        });
        registerProvider(new ValueProvider() {
            @Override
            public String name() {
                return "max";
            }

            @Override
            public ExpressionResult resolve(ExpressionContext context, String rawInput) {
                List<String> args = splitArgs(renderNestedOrRaw(context, rawInput));
                if (args.isEmpty()) {
                    return ExpressionResult.failure("max:" + rawInput, "max requires at least one value");
                }
                double value = parseDouble(args.get(0), "max value");
                for (int i = 1; i < args.size(); i++) {
                    value = Math.max(value, parseDouble(args.get(i), "max value"));
                }
                return ExpressionResult.success("max:" + rawInput, formatNumber(value));
            }
        });
        registerProvider(new ValueProvider() {
            @Override
            public String name() {
                return "randomInt";
            }

            @Override
            public ExpressionResult resolve(ExpressionContext context, String rawInput) {
                List<String> args = splitArgs(renderNestedOrRaw(context, rawInput));
                if (args.size() != 2) {
                    return ExpressionResult.failure("randomInt:" + rawInput, "randomInt requires min and max");
                }
                int min = parseInt(args.get(0), "randomInt min");
                int max = parseInt(args.get(1), "randomInt max");
                if (max < min) {
                    return ExpressionResult.failure("randomInt:" + rawInput, "randomInt max is smaller than min");
                }
                return ExpressionResult.success("randomInt:" + rawInput, String.valueOf(min + random.nextInt(max - min + 1)));
            }
        });
        registerProvider(new ValueProvider() {
            @Override
            public String name() {
                return "randomDouble";
            }

            @Override
            public ExpressionResult resolve(ExpressionContext context, String rawInput) {
                List<String> args = splitArgs(renderNestedOrRaw(context, rawInput));
                if (args.size() != 2) {
                    return ExpressionResult.failure("randomDouble:" + rawInput, "randomDouble requires min and max");
                }
                double min = parseDouble(args.get(0), "randomDouble min");
                double max = parseDouble(args.get(1), "randomDouble max");
                if (max < min) {
                    return ExpressionResult.failure("randomDouble:" + rawInput, "randomDouble max is smaller than min");
                }
                double range = max - min;
                if (!Double.isFinite(range)) {
                    return ExpressionResult.failure("randomDouble:" + rawInput, "randomDouble range is not finite");
                }
                return ExpressionResult.success("randomDouble:" + rawInput, formatNumber(min + (random.nextDouble() * range)));
            }
        });
        registerProvider(new ValueProvider() {
            @Override
            public String name() {
                return "weight";
            }

            @Override
            public ExpressionResult resolve(ExpressionContext context, String rawInput) {
                List<String> args = splitArgs(renderNestedOrRaw(context, rawInput));
                if (args.isEmpty()) {
                    return ExpressionResult.failure("weight:" + rawInput, "weight requires at least one weight");
                }
                double total = 0.0D;
                List<Double> weights = new ArrayList<Double>();
                for (String arg : args) {
                    double weight = parseDouble(arg, "weight");
                    if (weight < 0.0D) {
                        return ExpressionResult.failure("weight:" + rawInput, "weight cannot be negative");
                    }
                    weights.add(Double.valueOf(weight));
                    total += weight;
                    if (!Double.isFinite(total)) {
                        return ExpressionResult.failure("weight:" + rawInput, "total weight is not finite");
                    }
                }
                if (total <= 0.0D) {
                    return ExpressionResult.failure("weight:" + rawInput, "total weight must be positive");
                }
                double roll = random.nextDouble() * total;
                double cursor = 0.0D;
                for (int i = 0; i < weights.size(); i++) {
                    cursor += weights.get(i).doubleValue();
                    if (!Double.isFinite(cursor)) {
                        return ExpressionResult.failure("weight:" + rawInput, "weight cursor is not finite");
                    }
                    if (roll < cursor) {
                        return ExpressionResult.success("weight:" + rawInput, String.valueOf(i + 1));
                    }
                }
                return ExpressionResult.success("weight:" + rawInput, String.valueOf(weights.size()));
            }
        });
        registerProvider(new ValueProvider() {
            @Override
            public String name() {
                return "date";
            }

            @Override
            public ExpressionResult resolve(ExpressionContext context, String rawInput) {
                String format = rawInput == null || rawInput.trim().isEmpty() ? "yyyy-MM-dd HH:mm:ss" : rawInput.trim();
                return ExpressionResult.success("date:" + rawInput, new SimpleDateFormat(format, Locale.CHINA).format(new Date()));
            }
        });
        registerProvider(new ValueProvider() {
            @Override
            public String name() {
                return "timestamp";
            }

            @Override
            public ExpressionResult resolve(ExpressionContext context, String rawInput) {
                return ExpressionResult.success("timestamp:" + rawInput, String.valueOf(System.currentTimeMillis()));
            }
        });
        registerProvider(new ValueProvider() {
            @Override
            public String name() {
                return "papi";
            }

            @Override
            public ExpressionResult resolve(ExpressionContext context, String rawInput) {
                Player player = context.getPlayer();
                if (player == null) {
                    return ExpressionResult.failure("papi:" + rawInput, "player is required");
                }
                if (placeholders == null || !placeholders.isAvailable()) {
                    return ExpressionResult.failure("papi:" + rawInput, "PlaceholderAPI is not available");
                }
                return ExpressionResult.success("papi:" + rawInput, placeholders.parse(player, rawInput));
            }
        });
        registerProvider(new ValueProvider() {
            @Override
            public String name() {
                return "permission";
            }

            @Override
            public ExpressionResult resolve(ExpressionContext context, String rawInput) {
                Player player = context.getPlayer();
                if (player == null) {
                    return ExpressionResult.failure("permission:" + rawInput, "player is required");
                }
                return ExpressionResult.success("permission:" + rawInput, String.valueOf(player.hasPermission(rawInput)));
            }
        });
        registerProvider(new ValueProvider() {
            @Override
            public String name() {
                return "balance";
            }

            @Override
            public ExpressionResult resolve(ExpressionContext context, String rawInput) {
                if (context.getPlayerId() == null) {
                    return ExpressionResult.failure("balance:" + rawInput, "player id is required");
                }
                CurrencyRef currency = CurrencyRef.parse(rawInput);
                if (economy == null || !economy.isAvailable(currency)) {
                    return ExpressionResult.failure("balance:" + rawInput, "currency is not available: " + currency.key());
                }
                double balance = context.getPlayer() != null
                        ? economy.getBalance(context.getPlayer(), currency)
                        : economy.getBalance(context.getPlayerId(), currency);
                return ExpressionResult.success("balance:" + rawInput, formatNumber(balance));
            }
        });
        registerProvider(new ValueProvider() {
            @Override
            public String name() {
                return "has";
            }

            @Override
            public ExpressionResult resolve(ExpressionContext context, String rawInput) {
                if (context.getPlayerId() == null) {
                    return ExpressionResult.failure("has:" + rawInput, "player id is required");
                }
                int split = rawInput == null ? -1 : rawInput.lastIndexOf(':');
                if (split < 0) {
                    return ExpressionResult.failure("has:" + rawInput, "has requires currency and amount");
                }
                CurrencyRef currency = CurrencyRef.parse(rawInput.substring(0, split));
                String amountInput = rawInput.substring(split + 1);
                ExpressionResult amountResult = renderNested(context, amountInput);
                if (!amountResult.isSuccess()) {
                    return amountResult;
                }
                double amount = EconomyAmounts.parsePositive(amountResult.getValue());
                if (economy == null || !economy.isAvailable(currency)) {
                    return ExpressionResult.failure("has:" + rawInput, "currency is not available: " + currency.key());
                }
                boolean has = context.getPlayer() != null
                        ? economy.has(context.getPlayer(), currency, amount)
                        : economy.has(context.getPlayerId(), currency, amount);
                return ExpressionResult.success("has:" + rawInput, String.valueOf(has));
            }
        });
    }

    private ExpressionResult renderNested(ExpressionContext context, String rawInput) {
        String raw = rawInput == null ? "" : rawInput;
        return raw.indexOf('{') < 0 ? ExpressionResult.success(raw, raw) : render(context.child(), raw);
    }

    private String renderNestedOrRaw(ExpressionContext context, String rawInput) {
        ExpressionResult rendered = renderNested(context, rawInput);
        if (!rendered.isSuccess()) {
            throw new IllegalArgumentException(rendered.getMessage());
        }
        return rendered.getValue();
    }

    private String unwrap(String value) {
        if (value.startsWith("{") && value.endsWith("}") && value.length() >= 2) {
            return value.substring(1, value.length() - 1).trim();
        }
        return value;
    }

    private int findClosingBrace(String value, int start) {
        int depth = 0;
        for (int i = start; i < value.length(); i++) {
            char current = value.charAt(i);
            if (current == '{') {
                depth++;
            } else if (current == '}') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    private List<String> splitArgs(String value) {
        List<String> args = new ArrayList<String>();
        if (value == null || value.trim().isEmpty()) {
            return args;
        }
        String[] parts = value.split(":");
        for (String part : parts) {
            args.add(part.trim());
        }
        return args;
    }

    private double parseDouble(String value, String label) {
        double parsed;
        try {
            parsed = Double.parseDouble(value.trim());
        } catch (Exception exception) {
            throw new IllegalArgumentException(label + " is not numeric: " + value);
        }
        if (!Double.isFinite(parsed)) {
            throw new IllegalArgumentException(label + " is not finite: " + value);
        }
        return parsed;
    }

    private int parseInt(String value, String label) {
        try {
            return Integer.parseInt(value.trim());
        } catch (Exception exception) {
            throw new IllegalArgumentException(label + " is not integer: " + value);
        }
    }

    private String formatNumber(double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("number is not finite");
        }
        if (Math.rint(value) == value) {
            return String.valueOf((long) value);
        }
        return String.valueOf(value);
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ENGLISH).replace('-', '_');
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }
}
