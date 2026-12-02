package org.example.meetingbe.service.user;

import com.github.benmanes.caffeine.cache.*;
import org.example.meetingbe.model.User;
import org.example.meetingbe.repository.IUserRepo;
import org.example.meetingbe.service.mailSender.MailRegister;
import org.springframework.stereotype.Service;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;

@Service
public class PasswordChangeService {
    private final IUserRepo users;
    private final PasswordEncoder encoder;
    private final MailRegister mail;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final Object[] locks = new Object[64];
    private final Cache<Long, Challenge> challenges = Caffeine.newBuilder().maximumSize(10000)
            .expireAfterWrite(Duration.ofMinutes(5)).build();
    private final Cache<Long, Instant> sent = Caffeine.newBuilder().maximumSize(10000)
            .expireAfterWrite(Duration.ofMinutes(1)).build();
    private final Cache<Long, Integer> passwordFailures = Caffeine.newBuilder().maximumSize(10000)
            .expireAfterWrite(Duration.ofMinutes(5)).build();
    private static class Challenge {
        String id, otpHash, sessionHash, email, oldHash, newHash;
        Instant expires;
        long version;
        int attempts;
    }
    public record Sent(String requestId, String maskedEmail, int expiresInSeconds, int retryAfterSeconds) {}
    @org.springframework.beans.factory.annotation.Autowired
    public PasswordChangeService(IUserRepo users, PasswordEncoder encoder, MailRegister mail, TransactionTemplate transactions) {
        this(users, encoder, mail, transactions, Clock.systemUTC());
    }
    PasswordChangeService(IUserRepo users, PasswordEncoder encoder, MailRegister mail, TransactionTemplate transactions, Clock clock) {
        this.users = users; this.encoder = encoder; this.mail = mail; this.transactions = transactions; this.clock = clock;
        Arrays.setAll(locks, i -> new Object());
    }
    private Object lock(Long id) { return locks[Math.floorMod(id.hashCode(), locks.length)]; }
    private User account(String name) {
        User user = users.findByUserName(name);
        requireAccount(user);
        return user;
    }
    private void requireAccount(User user) {
        if (user == null || Boolean.TRUE.equals(user.getStatus())) fail(HttpStatus.FORBIDDEN, "Tài khoản không hợp lệ.");
        if ("google".equals(user.getProvider())) fail(HttpStatus.BAD_REQUEST, "Tài khoản Google cần đổi mật khẩu tại Google.");
        if (user.getEmail() == null || user.getEmail().isBlank()) fail(HttpStatus.BAD_REQUEST, "Tài khoản chưa có email nhận OTP.");
    }
    public Sent request(String name, String token, String current, String password, String confirmation) {
        User user = account(name);
        synchronized (lock(user.getId())) {
            user = account(name);
            Integer failures = passwordFailures.getIfPresent(user.getId());
            if (failures != null && failures >= 5)
                fail(HttpStatus.TOO_MANY_REQUESTS, "Đã nhập sai mật khẩu hiện tại nhiều lần. Vui lòng thử lại sau 5 phút.");
            if (current == null || current.isEmpty() || current.getBytes(StandardCharsets.UTF_8).length > 72
                    || !encoder.matches(current, user.getPassword())) {
                passwordFailures.put(user.getId(), failures == null ? 1 : failures + 1);
                fail(HttpStatus.BAD_REQUEST, "Mật khẩu hiện tại không đúng.");
            }
            passwordFailures.invalidate(user.getId());
            if (password == null || password.length() < 8 || password.length() > 64
                    || password.getBytes(StandardCharsets.UTF_8).length > 72)
                fail(HttpStatus.BAD_REQUEST, "Mật khẩu mới cần 8–64 ký tự và tối đa 72 byte UTF-8.");
            if (!password.equals(confirmation)) fail(HttpStatus.BAD_REQUEST, "Xác nhận mật khẩu mới không khớp.");
            if (encoder.matches(password, user.getPassword())) fail(HttpStatus.BAD_REQUEST, "Mật khẩu mới phải khác mật khẩu hiện tại.");
            return deliver(user, token, encoder.encode(password));
        }
    }
    public Sent resend(String name, String token, String requestId) {
        User user = account(name);
        synchronized (lock(user.getId())) {
            user = account(name);
            Challenge value = challenges.getIfPresent(user.getId());
            if (value == null || !value.expires.isAfter(clock.instant()) || !Objects.equals(value.id, requestId)
                    || !Objects.equals(value.sessionHash, digest(token)) || value.version != user.getTokenVersion()
                    || !Objects.equals(value.oldHash, user.getPassword()) || !Objects.equals(value.email, user.getEmail()))
                fail(HttpStatus.BAD_REQUEST, "Yêu cầu hết hạn hoặc không hợp lệ. Hãy nhập lại mật khẩu để yêu cầu mã mới.");
            return deliver(user, token, value.newHash);
        }
    }
    private Sent deliver(User user, String token, String newHash) {
            Instant last = sent.getIfPresent(user.getId());
            if (last != null && clock.instant().isBefore(last.plusSeconds(60)))
                fail(HttpStatus.TOO_MANY_REQUESTS, "Vui lòng chờ 60 giây trước khi gửi lại OTP.");
            String otp = String.format(Locale.ROOT, "%06d", random.nextInt(1000000));
            Challenge value = new Challenge();
            value.id = UUID.randomUUID().toString(); value.otpHash = digest(value.id + otp);
            value.sessionHash = digest(token); value.email = user.getEmail(); value.oldHash = user.getPassword();
            value.newHash = newHash; value.version = user.getTokenVersion();
            value.expires = clock.instant().plusSeconds(300);
            challenges.invalidate(user.getId());
            sent.put(user.getId(), clock.instant());
            try { mail.sendPasswordChangeOtp(user.getEmail(), otp); }
            catch (Exception e) { fail(HttpStatus.SERVICE_UNAVAILABLE, "Không gửi được OTP. Vui lòng thử lại sau hoặc kiểm tra cấu hình email."); }
            challenges.put(user.getId(), value);
            int at = user.getEmail().indexOf('@');
            String masked = at > 0 ? user.getEmail().substring(0, 1) + "***" + user.getEmail().substring(at) : "***";
            return new Sent(value.id, masked, 300, 60);
    }
    public void confirm(String name, String token, String requestId, String otp) {
        User user = account(name);
        synchronized (lock(user.getId())) {
            Challenge value = challenges.getIfPresent(user.getId());
            if (value == null || !value.expires.isAfter(clock.instant()) || !Objects.equals(value.id, requestId)
                    || !Objects.equals(value.sessionHash, digest(token)))
                fail(HttpStatus.BAD_REQUEST, "Yêu cầu đổi mật khẩu đã hết hạn hoặc không thuộc phiên đăng nhập này. Hãy yêu cầu OTP mới.");
            if (otp == null || !otp.matches("[0-9]{6}") || !MessageDigest.isEqual(
                    value.otpHash.getBytes(StandardCharsets.UTF_8), digest(value.id + otp).getBytes(StandardCharsets.UTF_8))) {
                if (++value.attempts >= 5) challenges.invalidate(user.getId());
                fail(HttpStatus.BAD_REQUEST, value.attempts >= 5 ? "Đã nhập sai OTP 5 lần. Hãy yêu cầu mã mới." : "OTP không đúng. Vui lòng nhập lại.");
            }
            transactions.executeWithoutResult(status -> {
                User fresh = users.lockRewardUserByName(name).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
                requireAccount(fresh);
                if (!Objects.equals(value.oldHash, fresh.getPassword()) || !Objects.equals(value.email, fresh.getEmail())
                        || value.version != fresh.getTokenVersion())
                    fail(HttpStatus.CONFLICT, "Thông tin tài khoản đã thay đổi. Hãy yêu cầu OTP mới.");
                if (users.changePasswordIfUnchanged(fresh.getId(), value.oldHash, value.newHash, value.version, value.email) != 1)
                    fail(HttpStatus.CONFLICT, "Thông tin tài khoản đã thay đổi. Hãy yêu cầu OTP mới.");
            });
            challenges.invalidate(user.getId());
        }
    }
    private static String digest(String text) {
        if (text == null || text.isBlank()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private static void fail(HttpStatus status, String message) { throw new ResponseStatusException(status, message); }
}
