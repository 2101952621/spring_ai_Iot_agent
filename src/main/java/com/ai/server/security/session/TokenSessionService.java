package com.ai.server.security.session;

import com.ai.server.service.RedisService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class TokenSessionService {

    private static final String SESSION_KEY_PREFIX = "auth:session:";
    private static final String SESSION_INDEX_KEY_PREFIX = "auth:user:sessions:";
    private static final String BLACKLIST_KEY_PREFIX = "auth:blacklist:";

    private final RedisService redisService;

    public void createSession(String userId, String sessionId, TokenSession session, long ttlMillis) {
        String sessionKey = SESSION_KEY_PREFIX + userId + ":" + sessionId;
        redisService.setCacheObject(sessionKey, session, ttlMillis, TimeUnit.MILLISECONDS);
        String indexKey = SESSION_INDEX_KEY_PREFIX + userId;
        redisService.setCacheSet(indexKey, Set.of(sessionId));
        redisService.expire(indexKey, ttlMillis, TimeUnit.MILLISECONDS);
    }

    /**
     * 校验会话是否存活（Refresh 时调用：已登出或被吊销的 Refresh Token 拒绝续期）
     */
    public boolean isSessionAlive(String userId, String sessionId) {
        return Boolean.TRUE.equals(redisService.hasKey(SESSION_KEY_PREFIX + userId + ":" + sessionId));
    }

    /**
     * 销毁会话（登出 / Token 轮换时调用），同时把对应 Token 加入黑名单
     */
    public void destroySession(String userId, String sessionId) {
        redisService.deleteObject(SESSION_KEY_PREFIX + userId + ":" + sessionId);
        redisService.deleteCacheSetValue(SESSION_INDEX_KEY_PREFIX + userId, sessionId);
    }

    public int revokeAllSessions(String userId) {
        String indexKey = SESSION_INDEX_KEY_PREFIX + userId;
        Set<Object> sessionIds = redisService.getCacheSet(indexKey);
        if (sessionIds == null || sessionIds.isEmpty()) {
            return 0;
        }
        for (Object sessionId : sessionIds) {
            redisService.deleteObject(SESSION_KEY_PREFIX + userId + ":" + sessionId);
        }
        redisService.deleteObject(indexKey);
        return sessionIds.size();
    }

    @SuppressWarnings("unchecked")
    public List<TokenSession> listSessions(String userId) {
        Set<Object> sessionIds = redisService.getCacheSet(SESSION_INDEX_KEY_PREFIX + userId);
        List<TokenSession> sessions = new ArrayList<>();
        if (sessionIds == null) {
            return sessions;
        }
        for (Object sessionId : sessionIds) {
            TokenSession session = redisService.getCacheObject(SESSION_KEY_PREFIX + userId + ":" + sessionId);
            if (session != null) {
                sessions.add(session);
            }
        }
        return sessions;
    }

    public void blacklistToken(String jti, long remainingMillis) {
        if (remainingMillis <= 0) {
            return;
        }
        redisService.setCacheObject(BLACKLIST_KEY_PREFIX + jti, "1", remainingMillis, TimeUnit.MILLISECONDS);
        log.info("Token 已加入黑名单, jti={}, ttl={}ms", jti, remainingMillis);
    }

    public boolean isTokenBlacklisted(String jti) {
        return Boolean.TRUE.equals(redisService.hasKey(BLACKLIST_KEY_PREFIX + jti));
    }

    public void logout(String userId, String sessionId, String accessJti, long accessRemainingMillis) {
        destroySession(userId, sessionId);
        blacklistToken(accessJti, accessRemainingMillis);
        log.info("用户登出, userId={}, sessionId={}", userId, sessionId);
    }

    public void rotate(String userId, String oldSessionId, String oldRefreshJti, long oldRefreshRemainingMillis,
                       String newSessionId, TokenSession newSession, long ttlMillis) {
        destroySession(userId, oldSessionId);
        blacklistToken(oldRefreshJti, oldRefreshRemainingMillis);
        newSession.setLastRefreshTime(LocalDateTime.now().toString());
        createSession(userId, newSessionId, newSession, ttlMillis);
    }
}
