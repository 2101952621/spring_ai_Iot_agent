package com.ai.server.security.auth;

import com.ai.server.model.vo.UserVO;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuthResponse {

    private String token;
    private String refreshToken;
    /** Access Token 有效期（毫秒），前端用于调度静默续期 */
    private Long expiresIn;
    /** 登录用户信息（登录接口返回，前端免二次请求） */
    private UserVO user;
    /** 下次登录是否需要图形验证码（连续失败达到阈值后置 true） */
    private Boolean needCaptcha;

    public static AuthResponse of(String accessToken, String refreshToken, long expiresIn) {
        return AuthResponse.builder()
                .token(accessToken)
                .refreshToken(refreshToken)
                .expiresIn(expiresIn)
                .build();
    }
}
