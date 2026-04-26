package cc.mcstory.lmcore.internal.redis;

final class RedisTopicRoutingRules {
    private RedisTopicRoutingRules() {
    }

    static boolean matches(String subscribedTopic, String envelopeTopic) {
        if (subscribedTopic == null || envelopeTopic == null) {
            return false;
        }
        return subscribedTopic.trim().equalsIgnoreCase(envelopeTopic.trim());
    }
}
