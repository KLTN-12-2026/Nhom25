package org.example.meetingbe.controller;

import org.example.meetingbe.service.user.PasswordChangeService;
import org.example.meetingbe.security.jwt.JwtTokenProvider;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.Map;

@RestController
@RequestMapping("/api/user/change-password")
public class PasswordChangeController {
    private final PasswordChangeService service;
    private final JwtTokenProvider tokens;
    public PasswordChangeController(PasswordChangeService service, JwtTokenProvider tokens) {
        this.service = service; this.tokens = tokens;
    }
    public record Request(@NotNull @Size(min=1,max=128) String currentPassword,
            @NotNull @Size(min=8,max=64) String newPassword, @NotNull @Size(max=64) String confirmPassword) {}
    public record Confirmation(@NotBlank @Size(max=64) String requestId, @NotBlank @Size(max=20) String otp) {}
    public record Resend(@NotBlank @Size(max=64) String requestId) {}
    @PostMapping("/resend")
    public PasswordChangeService.Sent resend(@Valid @RequestBody Resend body, Authentication auth, HttpServletRequest http) {
        return service.resend(name(auth), tokens.getJwtFromRequest(http), body.requestId());
    }
    private String name(Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getPrincipal()))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Vui lòng đăng nhập.");
        return auth.getName();
    }
    @PostMapping("/otp")
    public PasswordChangeService.Sent request(@Valid @RequestBody Request body, Authentication auth, HttpServletRequest http) {
        return service.request(name(auth), tokens.getJwtFromRequest(http), body.currentPassword(), body.newPassword(), body.confirmPassword());
    }
    @PostMapping("/confirm")
    public Map<String,String> confirm(@Valid @RequestBody Confirmation body, Authentication auth, HttpServletRequest http) {
        service.confirm(name(auth), tokens.getJwtFromRequest(http), body.requestId(), body.otp());
        return Map.of("message", "Đổi mật khẩu thành công");
    }
}
