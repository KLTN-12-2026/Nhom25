package org.example.meetingbe.controller;

import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.*;
import java.util.*;

@RestControllerAdvice
public class ApiErrors {
    @ExceptionHandler(jakarta.persistence.EntityNotFoundException.class)
    public ResponseEntity<?> missing() { return ResponseEntity.status(404).body(Map.of("message", "Không tìm thấy dữ liệu.")); }
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<?> status(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode()).body(Map.of("message", Objects.toString(e.getReason(), "Yêu cầu không hợp lệ.")));
    }
    @ExceptionHandler(org.springframework.web.bind.MethodArgumentNotValidException.class)
    public ResponseEntity<?> invalid(org.springframework.web.bind.MethodArgumentNotValidException e) {
        return ResponseEntity.badRequest().body(Map.of("message", "Dữ liệu không hợp lệ. Hãy kiểm tra các trường bắt buộc."));
    }
    @ExceptionHandler(org.springframework.dao.DataIntegrityViolationException.class)
    public ResponseEntity<?> conflict() { return ResponseEntity.status(409).body(Map.of("message", "Dữ liệu bị trùng hoặc không hợp lệ.")); }
    @ExceptionHandler({jakarta.mail.MessagingException.class, org.springframework.mail.MailException.class})
    public ResponseEntity<?> mail() { return ResponseEntity.status(503).body(Map.of("message", "Chưa gửi được email. Hãy kiểm tra cấu hình máy chủ email.")); }
}
