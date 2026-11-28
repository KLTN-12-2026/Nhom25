package org.example.meetingbe.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.example.meetingbe.security.jwt.JwtTokenProvider;
import org.example.meetingbe.service.meeting.MeetingAdmissionService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.*;
import java.util.*;

@RestController
@RequestMapping("/api/meetings/{code}")
public class MeetingAdmissionController {
    private final MeetingAdmissionService service;
    private final JwtTokenProvider jwt;
    public MeetingAdmissionController(MeetingAdmissionService service, JwtTokenProvider jwt) {
        this.service = service; this.jwt = jwt;
    }
    private String actor(Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getPrincipal()))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Vui lòng đăng nhập.");
        return auth.getName();
    }
    public record Join(@Size(max = 64) String passcode) {}
    public record Settings(boolean waitingRoomEnabled, boolean locked, @Size(max = 64) String passcode) {}
    @PostMapping("/join-requests")
    public MeetingAdmissionService.View request(@PathVariable String code, @Valid @RequestBody Join body, Authentication auth) {
        return service.request(code, actor(auth), body.passcode());
    }
    @GetMapping("/join-requests/me")
    public MeetingAdmissionService.View status(@PathVariable String code, Authentication auth) { return service.status(code, actor(auth)); }
    @DeleteMapping("/join-requests/me")
    public void cancel(@PathVariable String code, Authentication auth) { service.cancel(code, actor(auth)); }
    @GetMapping("/join-requests")
    public List<MeetingAdmissionService.View> pending(@PathVariable String code, Authentication auth) { return service.pending(code, actor(auth)); }
    @PostMapping("/join-requests/{id}/{action}")
    public MeetingAdmissionService.View review(@PathVariable String code, @PathVariable Long id,
            @PathVariable String action, Authentication auth) {
        if (!Set.of("approve", "reject").contains(action)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return service.review(code, actor(auth), id, action.equals("approve"));
    }
    @PatchMapping("/security")
    public MeetingAdmissionService.View settings(@PathVariable String code, @Valid @RequestBody Settings body, Authentication auth) {
        return service.settings(code, actor(auth), body.waitingRoomEnabled(), body.locked(), body.passcode());
    }
    @PostMapping("/connection-ticket")
    public Map<String, String> ticket(@PathVariable String code, Authentication auth, HttpServletRequest request) {
        return Map.of("ticket", service.issueTicket(code, actor(auth), jwt.getJwtFromRequest(request)));
    }
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> error(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode()).body(Map.of("message", Objects.toString(e.getReason(), "Yêu cầu không hợp lệ.")));
    }
    @ExceptionHandler(org.springframework.web.bind.MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, String>> invalid() {
        return ResponseEntity.badRequest().body(Map.of("message", "Mật mã không hợp lệ (tối đa 64 ký tự)."));
    }
}
