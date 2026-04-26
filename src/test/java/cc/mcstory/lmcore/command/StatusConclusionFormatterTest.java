package cc.mcstory.lmcore.command;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class StatusConclusionFormatterTest {
    @Test
    public void shouldExplainPlayerDirectoryBridgeFallback() {
        String conclusion = StatusConclusionFormatter.playerDirectoryConclusion(
                "bridge fallback to local, reason=拒绝连接 (Connection refused), count=13"
        );

        assertEquals("桥接不可用，当前已回退到本服在线玩家列表", conclusion);
    }

    @Test
    public void shouldExplainRedisOperational() {
        String conclusion = StatusConclusionFormatter.redisConclusion(
                true,
                true,
                "enabled=true, operational=true, channel=lmcore:events, endpoint=7.129.69.33:6379, topics=7, last-error=ok"
        );

        assertEquals("Redis 已连接，订阅线程运行正常", conclusion);
    }
}
