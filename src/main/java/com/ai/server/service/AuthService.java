package com.ai.server.service;

import com.ai.server.model.vo.LoginLogVO;
import com.ai.server.model.vo.UserVO;
import com.ai.server.security.auth.AuthResponse;
import com.ai.server.security.auth.LoginRequest;
import org.springframework.data.domain.Page;

public interface AuthService {

    AuthResponse login(LoginRequest request, String ip, String userAgent);

    AuthResponse refreshToken(String refreshToken);

    void logout(String accessToken);

    UserVO getCurrentUser();

    void changePassword(String oldPassword, String newPassword, String currentAccessToken);

    void deleteAccount(String currentAccessToken);


    boolean isCaptchaRequired(String username);


    Page<LoginLogVO> getMyLoginLogs(int page, int size);

    Page<LoginLogVO> getAllLoginLogs(int page, int size);
}
