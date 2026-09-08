package com.ai.server.model.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LoginLogVO {

    private Long id;

    private String email;

    /** 是否登录成功 */
    private Boolean success;

    /** 失败原因 */
    private String failReason;

    /** 登录 IP */
    private String ip;

    /** 浏览器 User-Agent */
    private String userAgent;

    /** 登录时间 */
    private LocalDateTime loginTime;
}
