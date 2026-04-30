package cc.mcstory.lmcore.internal.redis;

import org.junit.Test;

import java.lang.reflect.Method;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public final class RedisTopicRoutingRulesTest {
    @Test
    public void shouldMatchExactTopicWithoutWildcard() throws Exception {
        Method method = loadType().getDeclaredMethod("matches", String.class, String.class);
        method.setAccessible(true);

        assertTrue(((Boolean) method.invoke(null, "wechat.chat_activity", "wechat.chat_activity")).booleanValue());
        assertFalse(((Boolean) method.invoke(null, "wechat.chat_activity", "wechat.chat_activity.extra")).booleanValue());
        assertFalse(((Boolean) method.invoke(null, "wechat.chat_activity", "wechat.page_state_changed")).booleanValue());
        assertFalse(((Boolean) method.invoke(null, "wechat.chat_activity", null)).booleanValue());
    }

    @Test
    public void shouldMatchWildcardTopicPattern() throws Exception {
        Method method = loadType().getDeclaredMethod("matches", String.class, String.class);
        method.setAccessible(true);

        assertTrue(((Boolean) method.invoke(null, "player.*", "player.login")).booleanValue());
        assertTrue(((Boolean) method.invoke(null, "player.*", "player.server-change")).booleanValue());
        assertTrue(((Boolean) method.invoke(null, "PLAYER.*", "player.logout")).booleanValue());
        assertFalse(((Boolean) method.invoke(null, "player.*", "player")).booleanValue());
        assertFalse(((Boolean) method.invoke(null, "player.*", "quest.completed")).booleanValue());
    }

    private Class<?> loadType() {
        try {
            return Class.forName("cc.mcstory.lmcore.internal.redis.RedisTopicRoutingRules");
        } catch (ClassNotFoundException e) {
            fail("缺少 RedisTopicRoutingRules: " + e.getMessage());
            throw new IllegalStateException(e);
        }
    }
}
