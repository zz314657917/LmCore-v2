package cc.mcstory.lmcore.internal.item;

import cc.mcstory.lmcore.api.ItemLibraryProvider;
import org.junit.Test;

import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class ItemLibraryExpressionParserTest {
    @Test
    public void parsesMythicMobsFixedAmount() {
        ItemLibraryParseResult result = parser().parse("mm-钻石结晶*5");

        assertTrue(result.isSuccess());
        assertEquals(ItemLibraryProvider.MYTHIC_MOBS, result.getExpression().getProvider());
        assertEquals("钻石结晶", result.getExpression().getId());
        assertEquals(5, result.getExpression().getAmount());
    }

    @Test
    public void defaultsAmountToOne() {
        ItemLibraryParseResult result = parser().parse("mm-SkeletonKingSword");

        assertTrue(result.isSuccess());
        assertEquals(1, result.getExpression().getAmount());
    }

    @Test
    public void parsesRandomAmountWithinInclusiveRange() {
        ItemLibraryExpressionParser parser = parser();

        for (int i = 0; i < 100; i++) {
            ItemLibraryParseResult result = parser.parse("mm-SkeletonKingSword*{ri:1:4}");

            assertTrue(result.isSuccess());
            assertTrue(result.getExpression().getAmount() >= 1);
            assertTrue(result.getExpression().getAmount() <= 4);
        }
    }

    @Test
    public void parsesNeigeItemsRawParamsAndAmount() {
        ItemLibraryParseResult result = parser().parse("ni-xxx::{\"a\":\"b\"}*3");

        assertTrue(result.isSuccess());
        assertEquals(ItemLibraryProvider.NEIGE_ITEMS, result.getExpression().getProvider());
        assertEquals("xxx", result.getExpression().getId());
        assertEquals("{\"a\":\"b\"}", result.getExpression().getRawParams());
        assertEquals(3, result.getExpression().getAmount());
    }

    @Test
    public void rejectsInvalidExpressions() {
        assertFailure("abc-SkeletonKingSword");
        assertFailure("mm-*5");
        assertFailure("mm-SkeletonKingSword*0");
        assertFailure("mm-SkeletonKingSword*{ri:4:1}");
        assertFailure("mm-SkeletonKingSword*2305");
        assertFailure("mm-SkeletonKingSword*{ri:1:2305}");
    }

    @Test
    public void rejectsMythicMobsParams() {
        ItemLibraryParseResult result = parser().parse("mm-SkeletonKingSword::{\"level\":\"1\"}");

        assertFalse(result.isSuccess());
        assertTrue(result.getMessage().contains("MythicMobs"));
    }

    private void assertFailure(String expression) {
        assertFalse(expression, parser().parse(expression).isSuccess());
    }

    private ItemLibraryExpressionParser parser() {
        return new ItemLibraryExpressionParser(new Random(1L));
    }
}
