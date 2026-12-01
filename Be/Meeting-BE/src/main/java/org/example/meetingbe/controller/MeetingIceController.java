package org.example.meetingbe.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

/** Coturn REST credentials: only expiring credentials leave the backend. */
@RestController
@RequestMapping("/api/meeting")
public class MeetingIceController {
    private final String urls, secret;
    public MeetingIceController(@Value("${TURN_URLS:}") String urls,
                                @Value("${TURN_SHARED_SECRET:}") String secret) {
        this.urls = urls; this.secret = secret;
    }

    @GetMapping("/ice-config")
    public ResponseEntity<Map<String, Object>> config(Authentication auth) throws Exception {
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getPrincipal()))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        List<Object> servers = new ArrayList<>();
        servers.add(Map.of("urls", "stun:stun.l.google.com:19302"));
        if (!urls.isBlank() && !secret.isBlank()) {
            List<String> turnUrls = Arrays.stream(urls.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
            if (turnUrls.isEmpty() || turnUrls.stream().anyMatch(s -> !(s.startsWith("turn:") || s.startsWith("turns:"))))
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Cấu hình TURN_URLS không hợp lệ.");
            String username = (Instant.now().getEpochSecond() + 3600) + ":" + auth.getName();
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
            String credential = Base64.getEncoder().encodeToString(mac.doFinal(username.getBytes(StandardCharsets.UTF_8)));
            servers.add(Map.of("urls", turnUrls, "username", username, "credential", credential));
        } else if (!urls.isBlank() || !secret.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Cần cấu hình đủ TURN_URLS và TURN_SHARED_SECRET.");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("iceServers", servers));
    }
}
