package com.ai.server.security.session;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class TokenSession implements Serializable {

    /** 会话 ID（与 Refresh Token 的 jti 一致） */
    private String sessionId;

    /** 用户 ID */
    private String userId;

    /** 登录邮箱 */
    private String email;

    /** 登录 IP */
    private String ip;

    /** 浏览器 User-Agent（截断存储） */
    private String userAgent;

    /** 登录时间（ISO-8601，如 2026-08-18T10:15:30） */
    private String loginTime;

    /** 最后一次 Token 轮换时间（ISO-8601） */
    private String lastRefreshTime;
}
