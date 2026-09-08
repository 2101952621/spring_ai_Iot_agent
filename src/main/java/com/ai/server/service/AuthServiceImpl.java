package com.ai.server.service;

import cn.hutool.core.util.StrUtil;
import com.ai.server.common.exception.BusinessException;
import com.ai.server.model.entity.LoginLogEntity;
import com.ai.server.model.entity.UserEntity;
import com.ai.server.model.vo.LoginLogVO;
import com.ai.server.model.vo.UserVO;
import com.ai.server.repository.LoginLogRepository;
import com.ai.server.repository.UserRepository;
import com.ai.server.security.JwtTokenProvider;
import com.ai.server.security.SecurityUser;
import com.ai.server.security.SecurityUtils;
import com.ai.server.security.UserDetailsServiceImpl;
import com.ai.server.security.auth.AuthResponse;
import com.ai.server.security.auth.LoginRequest;
import com.ai.server.security.captcha.CaptchaService;
import com.ai.server.security.protection.LoginProtectionService;
import com.ai.server.security.session.TokenSession;
import com.ai.server.security.session.TokenSessionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {

    private static final Pattern PASSWORD_PATTERN = Pattern.compile("^(?=.*[A-Za-z])(?=.*\\d).{8,}$");

    private static final String DUMMY_BCRYPT_HASH =
            "$2a$10$N.zmdr9k7uOCQb376NoUnuTJ8iAt6Z5EHsM8lE8lYOtrx8CkQNGnu";

    private final UserRepository userRepository;
    private final LoginLogRepository loginLogRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;
    private final UserDetailsServiceImpl userDetailsService;
    private final TokenSessionService tokenSessionService;
    private final LoginProtectionService loginProtectionService;
    private final CaptchaService captchaService;

    // ==================== 登录 ====================

    @Override
    public AuthResponse login(LoginRequest request, String ip, String userAgent) {
        String username = request.getUsername().trim();

        loginProtectionService.checkNotLocked(username);

        if (loginProtectionService.isCaptchaRequired(username)) {
            captchaService.validate(request.getCaptchaId(), request.getCaptchaCode());
        }

        Optional<UserEntity> userOpt = userRepository.findByEmail(username);
        boolean passwordMatched = passwordEncoder.matches(request.getPassword(),
                userOpt.map(UserEntity::getPassword).orElse(DUMMY_BCRYPT_HASH));

        if (userOpt.isEmpty() || !passwordMatched) {
            recordLoginFailure(username, userOpt.map(UserEntity::getId).orElse(null),
                    "账号不存在或密码错误", ip, userAgent);
            int remaining = loginProtectionService.getRemainingAttempts(username);
            String hint = remaining > 0
                    ? "，剩余可尝试 " + remaining + " 次"
                    : "，失败次数已达上限";
            throw new BusinessException("邮箱或密码错误" + hint);
        }

        UserEntity user = userOpt.get();

        if (!user.getEnabled()) {
            recordLoginFailure(username, user.getId(), "账号已被禁用", ip, userAgent);
            throw new BusinessException("账号已被禁用，请联系管理员");
        }
        if (!user.getActivated()) {
            recordLoginFailure(username, user.getId(), "账号未激活", ip, userAgent);
            throw new BusinessException("账号未激活，请先前往邮箱激活账号");
        }

        loginProtectionService.recordSuccess(username);
        SecurityUser securityUser = userDetailsService.toSecurityUser(user);
        AuthResponse response = issueTokenPair(securityUser, ip, userAgent);

        user.setLastLoginTime(LocalDateTime.now());
        userRepository.save(user);

        response.setUser(toUserVO(securityUser));
        recordLoginSuccess(username, user.getId(), ip, userAgent);
        log.info("用户登录成功: {}, ip={}", username, ip);
        return response;
    }

    @Override
    public AuthResponse refreshToken(String refreshToken) {
        String token = stripBearer(refreshToken);
        if (StrUtil.isBlank(token) || !jwtTokenProvider.isTokenValidOfType(token, JwtTokenProvider.TYPE_REFRESH)) {
            throw new BusinessException(401, "刷新令牌无效或已过期，请重新登录");
        }
        String userId = jwtTokenProvider.extractUserId(token);
        String oldSessionId = jwtTokenProvider.extractJti(token);
        if (!tokenSessionService.isSessionAlive(userId, oldSessionId)) {
            throw new BusinessException(401, "登录状态已失效，请重新登录");
        }
        String username = jwtTokenProvider.extractUsername(token);
        UserEntity user = userRepository.findByEmail(username)
                .orElseThrow(() -> new BusinessException(401, "用户不存在，请重新登录"));
        if (!user.getEnabled() || !user.getActivated()) {
            tokenSessionService.destroySession(userId, oldSessionId);
            throw new BusinessException(401, "账号状态异常，请重新登录");
        }
        SecurityUser securityUser = userDetailsService.toSecurityUser(user);
        TokenSession oldSession = tokenSessionService.listSessions(userId).stream()
                .filter(s -> oldSessionId.equals(s.getSessionId()))
                .findFirst()
                .orElse(TokenSession.builder().userId(userId).email(username).build());

        String newRefreshToken = jwtTokenProvider.generateRefreshToken(securityUser);
        String newSessionId = jwtTokenProvider.extractJti(newRefreshToken);
        TokenSession newSession = TokenSession.builder()
                .sessionId(newSessionId)
                .userId(userId)
                .email(username)
                .ip(oldSession.getIp())
                .userAgent(oldSession.getUserAgent())
                .loginTime(oldSession.getLoginTime() != null ? oldSession.getLoginTime() : LocalDateTime.now().toString())
                .build();
        tokenSessionService.rotate(userId, oldSessionId,
                oldSessionId, jwtTokenProvider.getRemainingValidity(token),
                newSessionId, newSession, jwtTokenProvider.getRefreshExpiration());
        String newAccessToken = jwtTokenProvider.generateAccessToken(securityUser, newSessionId);
        return AuthResponse.of(newAccessToken, newRefreshToken,
                jwtTokenProvider.getRemainingValidity(newAccessToken));
    }

    @Override
    public void logout(String accessToken) {
        String token = stripBearer(accessToken);
        if (StrUtil.isBlank(token) || !jwtTokenProvider.isTokenValidOfType(token, JwtTokenProvider.TYPE_ACCESS)) {
            return;
        }
        String userId = jwtTokenProvider.extractUserId(token);
        String accessJti = jwtTokenProvider.extractJti(token);
        String sessionId = jwtTokenProvider.extractSessionId(token);
        tokenSessionService.logout(userId, sessionId, accessJti,
                jwtTokenProvider.getRemainingValidity(token));
    }

    @Override
    public UserVO getCurrentUser() {
        SecurityUser currentUser = SecurityUtils.currentUser();
        return toUserVO(currentUser);
    }

    @Override
    public void changePassword(String oldPassword, String newPassword, String currentAccessToken) {
        SecurityUser currentUser = SecurityUtils.currentUser();

        if (StrUtil.isBlank(oldPassword) || StrUtil.isBlank(newPassword)) {
            throw new BusinessException("旧密码和新密码不能为空");
        }
        if (!PASSWORD_PATTERN.matcher(newPassword).matches()) {
            throw new BusinessException("新密码强度不足：至少 8 位，且需同时包含字母和数字");
        }
        if (oldPassword.equals(newPassword)) {
            throw new BusinessException("新密码不能与旧密码相同");
        }

        UserEntity user = userRepository.findById(currentUser.getUuidId())
                .orElseThrow(() -> new BusinessException("用户不存在"));

        if (!passwordEncoder.matches(oldPassword, user.getPassword())) {
            throw new BusinessException("旧密码错误");
        }

        user.setPassword(passwordEncoder.encode(newPassword));
        userRepository.save(user);
        int revoked = tokenSessionService.revokeAllSessions(currentUser.getUuidId().toString());
        blacklistCurrentToken(currentAccessToken);
        log.info("用户修改密码, 所有会话已吊销({}): {}", revoked, currentUser.getEmail());
    }

    @Override
    public void deleteAccount(String currentAccessToken) {
        SecurityUser currentUser = SecurityUtils.currentUser();

        tokenSessionService.revokeAllSessions(currentUser.getUuidId().toString());
        blacklistCurrentToken(currentAccessToken);
        userRepository.deleteById(currentUser.getUuidId());
        log.info("用户注销账号: {}", currentUser.getEmail());
    }

    @Override
    public boolean isCaptchaRequired(String username) {
        if (StrUtil.isBlank(username)) {
            return false;
        }
        return loginProtectionService.isCaptchaRequired(username.trim());
    }

    @Override
    public Page<LoginLogVO> getMyLoginLogs(int page, int size) {
        SecurityUser currentUser = SecurityUtils.currentUser();
        return loginLogRepository
                .findByUserIdOrderByLoginTimeDesc(currentUser.getUuidId(), PageRequest.of(page, size))
                .map(this::toLoginLogVO);
    }

    @Override
    public Page<LoginLogVO> getAllLoginLogs(int page, int size) {
        return loginLogRepository
                .findAllByOrderByLoginTimeDesc(PageRequest.of(page, size))
                .map(this::toLoginLogVO);
    }

    private AuthResponse issueTokenPair(SecurityUser user, String ip, String userAgent) {
        String refreshToken = jwtTokenProvider.generateRefreshToken(user);
        String sessionId = jwtTokenProvider.extractJti(refreshToken);

        TokenSession session = TokenSession.builder()
                .sessionId(sessionId)
                .userId(user.getUuidId().toString())
                .email(user.getEmail())
                .ip(ip)
                .userAgent(StrUtil.maxLength(userAgent, 500))
                .loginTime(LocalDateTime.now().toString())
                .build();
        tokenSessionService.createSession(user.getUuidId().toString(), sessionId, session,
                jwtTokenProvider.getRefreshExpiration());

        String accessToken = jwtTokenProvider.generateAccessToken(user, sessionId);
        return AuthResponse.of(accessToken, refreshToken,
                jwtTokenProvider.getRemainingValidity(accessToken));
    }

    private void recordLoginSuccess(String email, java.util.UUID userId, String ip, String userAgent) {
        try {
            loginLogRepository.save(LoginLogEntity.builder()
                    .userId(userId).email(email).success(true)
                    .ip(ip).userAgent(StrUtil.maxLength(userAgent, 500))
                    .loginTime(LocalDateTime.now())
                    .build());
        } catch (Exception e) {
            log.error("登录成功日志写入失败: {}", e.getMessage());
        }
    }

    private void recordLoginFailure(String email, java.util.UUID userId, String reason, String ip, String userAgent) {
        loginProtectionService.recordFailure(email);
        try {
            loginLogRepository.save(LoginLogEntity.builder()
                    .userId(userId).email(email).success(false).failReason(reason)
                    .ip(ip).userAgent(StrUtil.maxLength(userAgent, 500))
                    .loginTime(LocalDateTime.now())
                    .build());
        } catch (Exception e) {
            log.error("登录失败日志写入失败: {}", e.getMessage());
        }
    }

    private void blacklistCurrentToken(String accessToken) {
        String token = stripBearer(accessToken);
        if (StrUtil.isNotBlank(token) && jwtTokenProvider.isTokenValidOfType(token, JwtTokenProvider.TYPE_ACCESS)) {
            tokenSessionService.blacklistToken(jwtTokenProvider.extractJti(token),
                    jwtTokenProvider.getRemainingValidity(token));
        }
    }

    private String stripBearer(String token) {
        if (token != null && token.startsWith("Bearer ")) {
            return token.substring(7);
        }
        return token;
    }

    private UserVO toUserVO(SecurityUser user) {
        return UserVO.builder()
                .id(user.getUuidId().toString())
                .email(user.getEmail())
                .firstName(user.getFirstName())
                .lastName(user.getLastName())
                .phone(user.getPhone())
                .role(user.getPrimaryRole())
                .enabled(user.isEnabled())
                .activated(user.isActivated())
                .build();
    }

    private LoginLogVO toLoginLogVO(LoginLogEntity entity) {
        return LoginLogVO.builder()
                .id(entity.getId())
                .email(entity.getEmail())
                .success(entity.getSuccess())
                .failReason(entity.getFailReason())
                .ip(entity.getIp())
                .userAgent(entity.getUserAgent())
                .loginTime(entity.getLoginTime())
                .build();
    }
}
