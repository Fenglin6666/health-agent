package com.health.user.auth;

import com.health.user.api.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 账号入口：发码、注册、登录、退出。
 */
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final VerificationCodeService codes;
    private final RegistrationService registration;
    private final LoginService logins;
    private final PasswordService passwords;

    public AuthController(VerificationCodeService codes, RegistrationService registration, LoginService logins,
                          PasswordService passwords) {
        this.codes = codes;
        this.registration = registration;
        this.logins = logins;
        this.passwords = passwords;
    }

    public record CodeRequest(
            @NotBlank(message = "邮箱不能为空") @Email(message = "邮箱格式不正确") String email,
            @NotBlank(message = "purpose 不能为空") String purpose) {
    }

    public record RegisterRequest(
            @NotBlank(message = "邮箱不能为空") @Email(message = "邮箱格式不正确") String email,
            @NotBlank(message = "验证码不能为空") String code,
            @NotBlank(message = "密码不能为空") String password) {
    }

    public record ResetRequest(
            @NotBlank(message = "邮箱不能为空") @Email(message = "邮箱格式不正确") String email,
            @NotBlank(message = "验证码不能为空") String code,
            @NotBlank(message = "新密码不能为空") String newPassword) {
    }

    public record ChangePasswordRequest(
            @NotBlank(message = "旧密码不能为空") String oldPassword,
            @NotBlank(message = "新密码不能为空") String newPassword) {
    }

    public record LoginRequest(
            @NotBlank(message = "邮箱不能为空") @Email(message = "邮箱格式不正确") String email,
            @NotBlank(message = "密码不能为空") String password) {
    }

    @PostMapping("/code")
    public Map<String, Object> sendCode(@Valid @RequestBody CodeRequest req) {
        CodePurpose purpose = CodePurpose.parse(req.purpose());
        if (purpose == null) {
            throw ApiException.badRequest("purpose 只能是 register / reset");
        }
        codes.send(req.email(), purpose);
        // 邮箱是否已注册都不改变这一句：能改就说明这条路径在泄露谁注册过
        return Map.of("status", "sent");
    }

    @PostMapping("/register")
    public Map<String, Object> register(@Valid @RequestBody RegisterRequest req) {
        return tokenBody(registration.register(req.email(), req.code(), req.password()));
    }

    @PostMapping("/login")
    public Map<String, Object> login(@Valid @RequestBody LoginRequest req, HttpServletRequest http) {
        // 失败计数只认连接的真实来源。X-Forwarded-For 是调用方自己填的，信它等于让人换着值绕过锁定
        return tokenBody(logins.signIn(req.email(), req.password(), http.getRemoteAddr()));
    }

    @PostMapping("/reset")
    public Map<String, Object> reset(@Valid @RequestBody ResetRequest req) {
        passwords.reset(req.email(), req.code(), req.newPassword());
        return Map.of("status", "reset");
    }

    @PostMapping("/password")
    public Map<String, Object> changePassword(@Valid @RequestBody ChangePasswordRequest req,
                                              @RequestHeader(value = "Authorization", required = false) String auth,
                                              HttpServletRequest http) {
        return tokenBody(passwords.change(BearerToken.extract(auth), req.oldPassword(), req.newPassword(),
                http.getRemoteAddr()));
    }

    @PostMapping("/logout")
    public Map<String, Object> logout(@RequestHeader(value = "Authorization", required = false) String authorization) {
        logins.logout(BearerToken.extract(authorization));
        return Map.of("status", "logged_out");
    }

    /** 令牌与过期时刻。两个入口（注册、登录）返回同一形状，前端只写一份处理。 */
    private static Map<String, Object> tokenBody(TokenService.IssuedToken issued) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("token", issued.value());
        out.put("expiresAt", issued.expiresAt().toString());
        return out;
    }
}
