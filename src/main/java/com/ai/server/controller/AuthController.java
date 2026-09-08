package com.ai.server.controller;

import com.ai.server.model.vo.LoginLogVO;
import com.ai.server.security.auth.AuthResponse;
import com.ai.server.security.auth.LoginRequest;
import com.ai.server.security.auth.RefreshTokenRequest;
import com.ai.server.security.captcha.CaptchaService;
import com.ai.server.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final CaptchaService captchaService;

    @PostMapping("/login")
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest) {
        AuthResponse response = authService.login(request, getClientIp(httpRequest), httpRequest.getHeader("User-Agent"));
        return ResponseEntity.ok(response);
    }

    @PostMapping("/login/public")
    public ResponseEntity<?> loginPublic(@Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest) {
        return login(request, httpRequest);
    }

    @PostMapping("/token")
    public ResponseEntity<?> refreshToken(@Valid @RequestBody RefreshTokenRequest request) {
        AuthResponse response = authService.refreshToken(request.getRefreshToken());
        return ResponseEntity.ok(response);
    }

    @PostMapping("/logout")
    public ResponseEntity<?> logout(@RequestHeader(value = "X-Authorization", required = false) String xAuth,
                                    @RequestHeader(value = "Authorization", required = false) String auth) {
        String accessToken = xAuth != null ? xAuth : auth;
        authService.logout(accessToken);
        return ResponseEntity.ok(Map.of("message", "已退出登录"));
    }

    @GetMapping("/user")
    public ResponseEntity<?> getCurrentUser() {
        return ResponseEntity.ok(authService.getCurrentUser());
    }

    @GetMapping("/captcha")
    public ResponseEntity<?> getCaptcha() {
        return ResponseEntity.ok(captchaService.generateCaptcha());
    }

    @GetMapping("/captcha/required")
    public ResponseEntity<?> isCaptchaRequired(@RequestParam("username") String username) {
        return ResponseEntity.ok(Map.of("required", authService.isCaptchaRequired(username)));
    }

    @GetMapping("/login-logs")
    public ResponseEntity<?> getMyLoginLogs(@RequestParam(value = "page", defaultValue = "0") int page,
                                            @RequestParam(value = "size", defaultValue = "20") int size) {
        Page<LoginLogVO> logs = authService.getMyLoginLogs(Math.max(0, page), Math.min(100, size));
        return ResponseEntity.ok(Map.of(
                "content", logs.getContent(),
                "totalElements", logs.getTotalElements(),
                "totalPages", logs.getTotalPages()
        ));
    }

    @GetMapping("/login-logs/all")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<?> getAllLoginLogs(@RequestParam(value = "page", defaultValue = "0") int page,
                                             @RequestParam(value = "size", defaultValue = "20") int size) {
        Page<LoginLogVO> logs = authService.getAllLoginLogs(Math.max(0, page), Math.min(100, size));
        return ResponseEntity.ok(Map.of(
                "content", logs.getContent(),
                "totalElements", logs.getTotalElements(),
                "totalPages", logs.getTotalPages()
        ));
    }

    @PostMapping("/changePassword")
    public ResponseEntity<?> changePassword(@RequestBody Map<String, String> request,
                                            @RequestHeader(value = "X-Authorization", required = false) String xAuth,
                                            @RequestHeader(value = "Authorization", required = false) String auth) {
        String currentAccessToken = xAuth != null ? xAuth : auth;
        authService.changePassword(request.get("oldPassword"), request.get("newPassword"), currentAccessToken);
        return ResponseEntity.ok(Map.of("message", "密码修改成功，所有设备需重新登录"));
    }

    @DeleteMapping("/account")
    public ResponseEntity<?> deleteAccount(@RequestHeader(value = "X-Authorization", required = false) String xAuth,
                                           @RequestHeader(value = "Authorization", required = false) String auth) {
        String currentAccessToken = xAuth != null ? xAuth : auth;
        authService.deleteAccount(currentAccessToken);
        return ResponseEntity.ok(Map.of("message", "账号已注销"));
    }

    private String getClientIp(HttpServletRequest request) {
        String ip = request.getHeader("X-Forwarded-For");
        if (ip != null && !ip.isBlank()) {
            return ip.split(",")[0].trim();
        }
        ip = request.getHeader("X-Real-IP");
        if (ip != null && !ip.isBlank()) {
            return ip;
        }
        return request.getRemoteAddr();
    }
}
