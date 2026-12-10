package org.example.meetingbe.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.example.meetingbe.service.CloudflareTurnService;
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
    private final CloudflareTurnService cloudflare;
    public MeetingIceController(String urls, String secret) { this(urls, secret, null); }
    @Autowired
    public MeetingIceController(@Value("${TURN_URLS:}") String urls,
                                @Value("${TURN_SHARED_SECRET:}") String secret,
                                CloudflareTurnService cloudflare) {
        this.urls = urls; this.secret = secret; this.cloudflare = cloudflare;
    }

    @GetMapping("/ice-config")
    public ResponseEntity<Map<String, Object>> config(Authentication auth) throws Exception {
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getPrincipal()))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        if (cloudflare != null && cloudflare.configured()) {
            if (!urls.isBlank() || !secret.isBlank())
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Chỉ cấu hình một nhà cung cấp TURN: Cloudflare hoặc Coturn.");
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(cloudflare.credentials(auth.getName()));
        }
        List<Object> servers = new ArrayList<>();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("turnConfigured", false);
        servers.add(Map.of("urls", "stun:stun.l.google.com:19302"));
        if (!urls.isBlank() && !secret.isBlank()) {
            List<String> turnUrls = Arrays.stream(urls.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
            if (turnUrls.isEmpty() || turnUrls.stream().anyMatch(s -> !validTurnUrl(s)))
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Cấu hình TURN_URLS không hợp lệ.");
            Instant expires = Instant.now().plusSeconds(3600);
            String username = expires.getEpochSecond() + ":" + auth.getName();
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
            String credential = Base64.getEncoder().encodeToString(mac.doFinal(username.getBytes(StandardCharsets.UTF_8)));
            servers.add(Map.of("urls", turnUrls, "username", username, "credential", credential));
            result.put("turnConfigured", true);
            result.put("credentialExpiresAt", expires.toString());
        } else if (!urls.isBlank() || !secret.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Cần cấu hình đủ TURN_URLS và TURN_SHARED_SECRET.");
        }
        result.put("iceServers", servers);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }
    private boolean validTurnUrl(String value) {
        var match = java.util.regex.Pattern.compile(
                "^(?:turn|turns):(?:[a-zA-Z0-9][a-zA-Z0-9.-]*|\\[[0-9a-fA-F:]+\\])(?::([0-9]{1,5}))?(?:\\?transport=(?:udp|tcp))?$")
                .matcher(value);
        return match.matches() && (match.group(1) == null
                || Integer.parseInt(match.group(1)) >= 1 && Integer.parseInt(match.group(1)) <= 65535);
    }
}
