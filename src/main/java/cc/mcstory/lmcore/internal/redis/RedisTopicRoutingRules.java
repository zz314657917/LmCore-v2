package cc.mcstory.lmcore.internal.redis;

import java.util.Locale;

final class RedisTopicRoutingRules {
    private RedisTopicRoutingRules() {
    }

    static boolean matches(String subscribedTopic, String envelopeTopic) {
        if (subscribedTopic == null || envelopeTopic == null) {
            return false;
        }
        String pattern = normalize(subscribedTopic);
        String topic = normalize(envelopeTopic);
        if (pattern.length() == 0 || topic.length() == 0) {
            return false;
        }
        if (pattern.indexOf('*') < 0) {
            return pattern.equals(topic);
        }
        return globMatches(pattern, topic);
    }

    private static String normalize(String topic) {
        return topic.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean globMatches(String pattern, String topic) {
        int patternIndex = 0;
        int topicIndex = 0;
        int starIndex = -1;
        int matchIndex = 0;
        while (topicIndex < topic.length()) {
            if (patternIndex < pattern.length()
                    && pattern.charAt(patternIndex) == topic.charAt(topicIndex)) {
                patternIndex++;
                topicIndex++;
            } else if (patternIndex < pattern.length()
                    && pattern.charAt(patternIndex) == '*') {
                starIndex = patternIndex;
                matchIndex = topicIndex;
                patternIndex++;
            } else if (starIndex >= 0) {
                patternIndex = starIndex + 1;
                matchIndex++;
                topicIndex = matchIndex;
            } else {
                return false;
            }
        }
        while (patternIndex < pattern.length()
                && pattern.charAt(patternIndex) == '*') {
            patternIndex++;
        }
        return patternIndex == pattern.length();
    }
}
