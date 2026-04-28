package cc.mcstory.lmcore.internal.item;

import cc.mcstory.lmcore.api.ItemLibraryProvider;

import java.util.Locale;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ItemLibraryExpressionParser {
    static final int MAX_AMOUNT = 2304;

    private static final Pattern FIXED_AMOUNT = Pattern.compile("^(.*)\\*(\\d+)$");
    private static final Pattern RANDOM_AMOUNT = Pattern.compile("^(.*)\\*\\{ri:(\\d+):(\\d+)\\}$", Pattern.CASE_INSENSITIVE);

    private final Random random;

    ItemLibraryExpressionParser() {
        this(new Random());
    }

    ItemLibraryExpressionParser(Random random) {
        this.random = random == null ? new Random() : random;
    }

    ItemLibraryParseResult parse(String expression) {
        String source = expression == null ? "" : expression.trim();
        if (source.length() == 0) {
            return ItemLibraryParseResult.failure("Item expression is empty");
        }

        AmountParseResult amountResult = parseAmount(source);
        if (!amountResult.success) {
            return ItemLibraryParseResult.failure(amountResult.message);
        }

        String body = amountResult.body.trim();
        String lower = body.toLowerCase(Locale.ENGLISH);
        if (lower.startsWith("mm-")) {
            return parseMythicMobs(source, body.substring(3), amountResult.amount);
        }
        if (lower.startsWith("ni-")) {
            return parseNeigeItems(source, body.substring(3), amountResult.amount);
        }
        return ItemLibraryParseResult.failure("Unsupported item expression prefix, expected mm- or ni-");
    }

    private ItemLibraryParseResult parseMythicMobs(String source, String body, int amount) {
        if (body.contains("::")) {
            return ItemLibraryParseResult.failure("MythicMobs item expressions do not support :: parameters");
        }
        String id = body.trim();
        if (id.length() == 0) {
            return ItemLibraryParseResult.failure("MythicMobs item id is empty");
        }
        return ItemLibraryParseResult.success(new ParsedItemLibraryExpression(
                source,
                ItemLibraryProvider.MYTHIC_MOBS,
                id,
                "",
                amount
        ));
    }

    private ItemLibraryParseResult parseNeigeItems(String source, String body, int amount) {
        String id = body;
        String rawParams = "";
        int paramIndex = body.indexOf("::");
        if (paramIndex >= 0) {
            id = body.substring(0, paramIndex);
            rawParams = body.substring(paramIndex + 2);
        }
        id = id.trim();
        if (id.length() == 0) {
            return ItemLibraryParseResult.failure("NeigeItems item id is empty");
        }
        return ItemLibraryParseResult.success(new ParsedItemLibraryExpression(
                source,
                ItemLibraryProvider.NEIGE_ITEMS,
                id,
                rawParams,
                amount
        ));
    }

    private AmountParseResult parseAmount(String source) {
        Matcher randomMatcher = RANDOM_AMOUNT.matcher(source);
        if (randomMatcher.matches()) {
            Integer minValue = parsePositiveInt(randomMatcher.group(2));
            Integer maxValue = parsePositiveInt(randomMatcher.group(3));
            if (minValue == null || maxValue == null) {
                return AmountParseResult.failure("Random amount is invalid");
            }
            int min = minValue.intValue();
            int max = maxValue.intValue();
            if (min <= 0 || max <= 0) {
                return AmountParseResult.failure("Random amount must be positive");
            }
            if (min > max) {
                return AmountParseResult.failure("Random amount min cannot be greater than max");
            }
            if (max > MAX_AMOUNT) {
                return AmountParseResult.failure("Item amount exceeds max " + MAX_AMOUNT);
            }
            int amount = min + random.nextInt(max - min + 1);
            return AmountParseResult.success(randomMatcher.group(1), amount);
        }

        Matcher fixedMatcher = FIXED_AMOUNT.matcher(source);
        if (fixedMatcher.matches()) {
            Integer amountValue = parsePositiveInt(fixedMatcher.group(2));
            if (amountValue == null) {
                return AmountParseResult.failure("Item amount is invalid");
            }
            int amount = amountValue.intValue();
            if (amount <= 0) {
                return AmountParseResult.failure("Item amount must be positive");
            }
            if (amount > MAX_AMOUNT) {
                return AmountParseResult.failure("Item amount exceeds max " + MAX_AMOUNT);
            }
            return AmountParseResult.success(fixedMatcher.group(1), amount);
        }

        return AmountParseResult.success(source, 1);
    }

    private Integer parsePositiveInt(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static final class AmountParseResult {
        private final boolean success;
        private final String body;
        private final int amount;
        private final String message;

        private AmountParseResult(boolean success, String body, int amount, String message) {
            this.success = success;
            this.body = body == null ? "" : body;
            this.amount = amount;
            this.message = message == null ? "" : message;
        }

        static AmountParseResult success(String body, int amount) {
            return new AmountParseResult(true, body, amount, "ok");
        }

        static AmountParseResult failure(String message) {
            return new AmountParseResult(false, "", 0, message);
        }
    }
}
