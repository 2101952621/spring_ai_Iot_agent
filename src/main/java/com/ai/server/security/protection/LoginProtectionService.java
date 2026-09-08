package com.ai.server.security.protection;

import com.ai.server.common.exception.BusinessException;
import com.ai.server.service.RedisService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class LoginProtectionService {

    private static final String FAIL_COUNT_KEY_PREFIX = "auth:login:fail:";
    private static final String LOCK_KEY_PREFIX = "auth:login:lock:";

    private final RedisService redisService;

    /** 连续失败多少次后锁定账号 */
    @Value("${app.security.login.max-fail-attempts:5}")
    private int maxFailAttempts;

    /** 锁定时长（分钟） */
    @Value("${app.security.login.lock-duration-minutes:15}")
    private int lockDurationMinutes;

    /** 失败多少次后要求图形验证码 */
    @Value("${app.security.login.captcha-threshold:3}")
    private int captchaThreshold;

    /**
     * 校验账号是否处于锁定状态，锁定中直接拒绝
     *
     * @throws BusinessException(423) 账号锁定中
     */
    public void checkNotLocked(String username) {
        if (Boolean.TRUE.equals(redisService.hasKey(LOCK_KEY_PREFIX + username))) {
            long remainSeconds = redisService.getExpire(LOCK_KEY_PREFIX + username);
            long remainMinutes = Math.max(1, remainSeconds / 60);
            throw new BusinessException(423, "密码错误次数过多，账号已锁定，请 " + remainMinutes + " 分钟后重试");
        }
    }

    /**
     * 是否需要图形验证码（失败次数达到阈值后开启）
     */
    public boolean isCaptchaRequired(String username) {
        return getFailCount(username) >= captchaThreshold;
    }

    /**
     * 记录一次登录失败：失败计数 +1，达到上限自动锁定
     *
     * @return 当前连续失败次数
     */
    public int recordFailure(String username) {
        String key = FAIL_COUNT_KEY_PREFIX + username;
        int count = getFailCount(username) + 1;
        // 计数窗口与锁定时长一致：超过窗口未尝试则重新计数（存 String 避免 JSON 反序列化类型歧义）
        redisService.setCacheObject(key, String.valueOf(count), (long) lockDurationMinutes, TimeUnit.MINUTES);

        if (count >= maxFailAttempts) {
            redisService.setCacheObject(LOCK_KEY_PREFIX + username, "1", (long) lockDurationMinutes, TimeUnit.MINUTES);
            redisService.deleteObject(key);
            log.warn("账号登录失败达 {} 次，锁定 {} 分钟: {}", maxFailAttempts, lockDurationMinutes, username);
        }
        return count;
    }

    /**
     * 登录成功：清除失败计数与锁定状态
     */
    public void recordSuccess(String username) {
        redisService.deleteObject(FAIL_COUNT_KEY_PREFIX + username);
        redisService.deleteObject(LOCK_KEY_PREFIX + username);
    }

    /**
     * 剩余可尝试次数（用于提示）
     */
    public int getRemainingAttempts(String username) {
        return Math.max(0, maxFailAttempts - getFailCount(username));
    }

    /** 读取连续失败计数（Redis JSON 序列化统一存取 String，避免反序列化类型歧义） */
    private int getFailCount(String username) {
        String fails = redisService.getCacheObject(FAIL_COUNT_KEY_PREFIX + username);
        if (fails == null) {
            return 0;
        }
        try {
            return Integer.parseInt(fails);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
