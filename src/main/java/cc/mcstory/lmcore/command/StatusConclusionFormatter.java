package cc.mcstory.lmcore.command;

public final class StatusConclusionFormatter {
    private StatusConclusionFormatter() {
    }

    public static String playerDirectoryConclusion(String statusMessage) {
        String status = normalize(statusMessage);
        if (status.startsWith("bridge fallback to local")) {
            return "桥接不可用，当前已回退到本服在线玩家列表";
        }
        if (status.startsWith("bridge available")) {
            return "桥接可用，当前可查询全服在线玩家列表";
        }
        if (status.startsWith("bridge enabled")) {
            return "桥接已启用，正在等待桥接查询结果";
        }
        if (status.startsWith("local-only")) {
            return "桥接未启用，当前只查询本服在线玩家列表";
        }
        if (status.startsWith("stopped")) {
            return "玩家目录服务已停止";
        }
        return "玩家目录状态待确认，请结合详细状态排查";
    }

    public static String redisConclusion(boolean enabled, boolean operational, String statusMessage) {
        if (!enabled) {
            return "Redis 未启用";
        }
        if (operational) {
            return "Redis 已连接，订阅线程运行正常";
        }
        String status = normalize(statusMessage);
        if (status.contains("last-error=pending")) {
            return "Redis 正在建立连接，请等待订阅线程完成初始化";
        }
        return "Redis 未就绪，请检查连接、认证和订阅线程";
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase();
    }
}
