package com.ai.server.security.captcha;

import cn.hutool.captcha.CaptchaUtil;
import cn.hutool.captcha.LineCaptcha;
import cn.hutool.core.util.IdUtil;
import com.ai.server.common.exception.BusinessException;
import com.ai.server.service.RedisService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class CaptchaService {

    private static final String CAPTCHA_KEY_PREFIX = "auth:captcha:";
    private static final long CAPTCHA_TTL_MINUTES = 5;
    private final RedisService redisService;

    public Map<String, String> generateCaptcha() {
        LineCaptcha captcha = CaptchaUtil.createLineCaptcha(120, 40, 4, 20);
        String captchaId = IdUtil.fastSimpleUUID();

        redisService.setCacheObject(CAPTCHA_KEY_PREFIX + captchaId,
                captcha.getCode().toLowerCase(), CAPTCHA_TTL_MINUTES, TimeUnit.MINUTES);

        Map<String, String> result = new HashMap<>();
        result.put("captchaId", captchaId);
        result.put("image", captcha.getImageBase64Data());
        return result;
    }

    public void validate(String captchaId, String captchaCode) {
        if (captchaId == null || captchaId.isBlank() || captchaCode == null || captchaCode.isBlank()) {
            throw new BusinessException(400, "请输入验证码");
        }
        String key = CAPTCHA_KEY_PREFIX + captchaId;
        String expected = redisService.getCacheObject(key);
        redisService.deleteObject(key); // 一次性使用

        if (expected == null) {
            throw new BusinessException(400, "验证码已过期，请重新获取");
        }
        if (!expected.equalsIgnoreCase(captchaCode.trim())) {
            throw new BusinessException(400, "验证码错误");
        }
    }
}
