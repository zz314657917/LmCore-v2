package cc.mcstory.lmcore.api;

import cc.mcstory.lmcore.internal.json.DefaultJsonService;
import org.junit.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

public final class RedisEventEnvelopeTest {
    @Test
    public void shouldRoundTripThroughJsonService() throws Exception {
        Class<?> type = loadType();
        Constructor<?> constructor = type.getConstructor(
                String.class,
                String.class,
                String.class,
                String.class,
                String.class,
                Long.TYPE,
                String.class
        );
        Object envelope = constructor.newInstance(
                "evt-1",
                "wechat.direct_message_created",
                "server-a",
                "server-b",
                "00000000-0000-0000-0000-000000000001",
                123L,
                "{\"text\":\"hello\"}"
        );

        DefaultJsonService json = new DefaultJsonService();
        String raw = json.toJson(envelope);
        Object restored = json.fromJson(raw, type);

        assertEquals("evt-1", invokeString(restored, "eventId"));
        assertEquals("wechat.direct_message_created", invokeString(restored, "topic"));
        assertEquals("server-a", invokeString(restored, "originServerId"));
        assertEquals("server-b", invokeString(restored, "targetServerId"));
        assertEquals("00000000-0000-0000-0000-000000000001", invokeString(restored, "targetPlayerId"));
        assertEquals(Long.valueOf(123L), Long.valueOf(invokeLong(restored, "occurredAt")));
        assertEquals("{\"text\":\"hello\"}", invokeString(restored, "payloadJson"));
    }

    private Class<?> loadType() {
        try {
            return Class.forName("cc.mcstory.lmcore.api.RedisEventEnvelope");
        } catch (ClassNotFoundException e) {
            fail("缺少 RedisEventEnvelope API: " + e.getMessage());
            throw new IllegalStateException(e);
        }
    }

    private String invokeString(Object target, String name) throws Exception {
        Method method = target.getClass().getMethod(name);
        return (String) method.invoke(target);
    }

    private long invokeLong(Object target, String name) throws Exception {
        Method method = target.getClass().getMethod(name);
        return ((Long) method.invoke(target)).longValue();
    }
}
