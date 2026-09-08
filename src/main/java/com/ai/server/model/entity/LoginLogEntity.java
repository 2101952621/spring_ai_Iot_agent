package com.ai.server.model.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Entity
@Builder
@Table(name = "s_login_log")
@AllArgsConstructor
@NoArgsConstructor
public class LoginLogEntity implements Serializable {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    /** 用户id（登录失败且用户不存在时为空） */
    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "email", nullable = false, length = 100)
    private String email;

    /** 是否登录成功 */
    @Column(name = "success", nullable = false)
    private Boolean success;

    /** 失败原因（密码错误/账号禁用/验证码错误/账号锁定等） */
    @Column(name = "fail_reason", length = 200)
    private String failReason;

    /** 登录IP */
    @Column(name = "ip", length = 64)
    private String ip;

    /** 浏览器 User-Agent */
    @Column(name = "user_agent", length = 500)
    private String userAgent;

    @Column(name = "login_time", nullable = false)
    private LocalDateTime loginTime;
}
