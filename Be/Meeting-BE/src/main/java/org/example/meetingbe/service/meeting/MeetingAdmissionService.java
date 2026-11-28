package org.example.meetingbe.service.meeting;

import com.github.benmanes.caffeine.cache.*;
import org.example.meetingbe.model.*;
import org.example.meetingbe.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.security.SecureRandom;
import java.util.*;

@Service
public class MeetingAdmissionService {
    public record View(Long id, Long userId, String displayName, String status, Instant requestedAt,
                       Instant expiresAt, boolean waitingRoomEnabled, boolean locked, boolean passcodeRequired) {}
    public record Ticket(String room, String name, String jwt, long revision) {}
    private final IMeetingRepo meetings;
    private final IUserRepo users;
    private final IParticipantsRepo participants;
    private final MeetingJoinRequestRepository requests;
    private final MeetingAccessAuditRepository audit;
    private final MeetingRoomSessions sessions;
    private final TransactionTemplate tx;
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder();
    private final SecureRandom random = new SecureRandom();
    private final Cache<String, Ticket> tickets = Caffeine.newBuilder().maximumSize(10000)
            .expireAfterWrite(Duration.ofSeconds(30)).build();
    private final Cache<String, Integer> attempts = Caffeine.newBuilder().maximumSize(10000)
            .expireAfterWrite(Duration.ofMinutes(5)).build();

    public MeetingAdmissionService(IMeetingRepo meetings, IUserRepo users, IParticipantsRepo participants,
            MeetingJoinRequestRepository requests, MeetingAccessAuditRepository audit,
            MeetingRoomSessions sessions, TransactionTemplate tx) {
        this.meetings = meetings; this.users = users; this.participants = participants;
        this.requests = requests; this.audit = audit; this.sessions = sessions; this.tx = tx;
    }
    private ResponseStatusException error(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
    private Meeting room(String code) {
        Meeting m = meetings.findForUpdate(code).orElseThrow(() -> error(HttpStatus.NOT_FOUND, "Phòng không tồn tại."));
        if (m.getEndTime() != null) throw error(HttpStatus.CONFLICT, "Cuộc họp đã kết thúc.");
        return m;
    }
    private User account(String name) {
        User u = users.findByUserName(name);
        if (u == null) throw error(HttpStatus.UNAUTHORIZED, "Vui lòng đăng nhập lại.");
        if (Boolean.TRUE.equals(u.getStatus())) throw error(HttpStatus.FORBIDDEN, "Tài khoản đã bị khóa.");
        return u;
    }
    private boolean host(Meeting m, User u) { return m.getUser().getId().equals(u.getId()); }
    private void allowed(Meeting m, User u) {
        Participants p = participants.findByUserIdAndMeetingId(u.getId(), m.getId());
        if (p != null && p.isRemoved()) throw error(HttpStatus.FORBIDDEN, "Bạn đã bị chặn khỏi cuộc họp này.");
    }
    private void manager(Meeting m, User u, boolean hostOnly) {
        allowed(m, u);
        boolean co = m.getCoHost() != null && m.getCoHost().getId().equals(u.getId());
        if (!sessions.online(m.getCode(), u.getId()) || !(host(m, u) || (!hostOnly && co)))
            throw error(HttpStatus.FORBIDDEN, "Bạn không có quyền quản lý phòng chờ.");
    }
    private void log(Meeting m, User actor, Long target, String action) {
        audit.save(new MeetingAccessAudit(m.getId(), actor.getId(), target, action));
    }
    private void expire(Meeting m, MeetingJoinRequest r) {
        if (r != null && Set.of("PENDING", "APPROVED").contains(r.status)
                && r.expiresAt != null && !r.expiresAt.isAfter(Instant.now())
                && !sessions.online(m.getCode(), r.userId)) {
            r.status = "EXPIRED"; r.revision++; requests.save(r);
        }
    }
    private View view(Meeting m, User u, MeetingJoinRequest r) {
        String name = (Objects.toString(u.getFirstName(), "") + " " + Objects.toString(u.getLastName(), "")).trim();
        return new View(r == null ? null : r.id, u.getId(), name.isBlank() ? u.getUserName() : name,
                host(m, u) ? "APPROVED" : r == null ? "NONE" : r.status,
                r == null ? null : r.requestedAt, r == null ? null : r.expiresAt,
                m.isWaitingRoomEnabled(), m.isRoomLocked(), m.getPasscodeHash() != null);
    }
    public View status(String code, String name) {
        return tx.execute(s -> {
            Meeting m = room(code); User u = account(name); allowed(m, u);
            MeetingJoinRequest r = requests.findByMeetingIdAndUserId(m.getId(), u.getId()).orElse(null);
            expire(m, r); return view(m, u, r);
        });
    }
    public View request(String code, String name, String passcode) {
        validatePasscode(passcode, false);
        return tx.execute(s -> {
            Meeting m = room(code); User u = account(name); allowed(m, u);
            if (host(m, u)) return view(m, u, null);
            MeetingJoinRequest r = requests.findByMeetingIdAndUserId(m.getId(), u.getId()).orElse(null);
            expire(m, r);
            if (r != null && Set.of("PENDING", "APPROVED").contains(r.status)) return view(m, u, r);
            if (m.isRoomLocked()) throw error(HttpStatus.FORBIDDEN, "Phòng đã khóa, không nhận yêu cầu mới.");
            if (r != null && "REJECTED".equals(r.status) && r.reviewedAt.plusSeconds(60).isAfter(Instant.now()))
                throw error(HttpStatus.TOO_MANY_REQUESTS, "Yêu cầu bị từ chối. Hãy chờ một phút trước khi gửi lại.");
            String key = m.getId() + ":" + u.getId();
            int count = attempts.asMap().merge(key, 1, Integer::sum);
            if (count > 5) throw error(HttpStatus.TOO_MANY_REQUESTS, "Đã thử quá nhiều lần. Vui lòng chờ 5 phút.");
            if (m.getPasscodeHash() != null && !passwords.matches(Objects.toString(passcode, ""), m.getPasscodeHash()))
                throw error(HttpStatus.FORBIDDEN, "Mật mã phòng không đúng.");
            if (r == null) { r = new MeetingJoinRequest(); r.meetingId = m.getId(); r.userId = u.getId(); }
            r.status = m.isWaitingRoomEnabled() ? "PENDING" : "APPROVED";
            r.requestedAt = Instant.now(); r.expiresAt = r.requestedAt.plusSeconds(m.isWaitingRoomEnabled() ? 600 : 60);
            r.reviewedAt = null; r.reviewedBy = null; r.revision++;
            requests.save(r); log(m, u, u.getId(), "JOIN_" + r.status); return view(m, u, r);
        });
    }
    public void cancel(String code, String name) {
        tx.executeWithoutResult(s -> {
            Meeting m = room(code); User u = account(name);
            if (sessions.online(code, u.getId())) throw error(HttpStatus.CONFLICT, "Hãy dùng thao tác rời phòng.");
            revoke(m, u.getId()); log(m, u, u.getId(), "JOIN_CANCELLED");
        });
    }
    public List<View> pending(String code, String name) {
        return tx.execute(s -> {
            Meeting m = room(code); User u = account(name); manager(m, u, false);
            return requests.findByMeetingIdAndStatusOrderByRequestedAtAsc(m.getId(), "PENDING").stream()
                    .peek(r -> expire(m, r)).filter(r -> "PENDING".equals(r.status))
                    .map(r -> view(m, users.findById(r.userId).orElseThrow(), r)).toList();
        });
    }
    public View review(String code, String name, Long id, boolean approve) {
        return tx.execute(s -> {
            Meeting m = room(code); User u = account(name); manager(m, u, false);
            MeetingJoinRequest r = requests.findById(id).filter(v -> v.meetingId.equals(m.getId()))
                    .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "Không tìm thấy yêu cầu."));
            expire(m, r);
            if (!"PENDING".equals(r.status)) throw error(HttpStatus.CONFLICT, "Yêu cầu đã được xử lý hoặc hết hạn.");
            User target = users.findById(r.userId).orElseThrow(); allowed(m, target);
            r.status = approve ? "APPROVED" : "REJECTED"; r.reviewedBy = u.getId();
            r.reviewedAt = Instant.now(); r.expiresAt = Instant.now().plusSeconds(60); r.revision++;
            requests.save(r); log(m, u, r.userId, r.status); return view(m, target, r);
        });
    }
    public View settings(String code, String name, boolean waiting, boolean locked, String passcode) {
        validatePasscode(passcode, true);
        return tx.execute(s -> {
            Meeting m = room(code); User u = account(name); manager(m, u, true);
            m.setWaitingRoomEnabled(waiting); m.setRoomLocked(locked);
            if (passcode != null) {
                if (!passcode.isEmpty() && (passcode.length() < 6 || passcode.length() > 64))
                    throw error(HttpStatus.BAD_REQUEST, "Mật mã phải có từ 6 đến 64 ký tự.");
                m.setPasscodeHash(passcode.isEmpty() ? null : passwords.encode(passcode));
            }
            meetings.save(m); log(m, u, null, "SECURITY_UPDATED"); return view(m, u, null);
        });
    }
    // Called inside the room transaction by signaling. Never trust the frontend admission flag.
    public void requireAdmission(Meeting m, User u) {
        account(u.getUserName()); allowed(m, u);
        if (host(m, u)) return;
        MeetingJoinRequest r = requests.findByMeetingIdAndUserId(m.getId(), u.getId()).orElse(null);
        expire(m, r);
        if (r == null || !"APPROVED".equals(r.status))
            throw error(HttpStatus.FORBIDDEN, "Bạn cần được duyệt trước khi vào phòng.");
    }
    public String issueTicket(String code, String name, String jwt) {
        return tx.execute(s -> {
            Meeting m = room(code); User u = account(name); requireAdmission(m, u);
            if (attempts.asMap().merge("ticket:" + u.getId(), 1, Integer::sum) > 30)
                throw error(HttpStatus.TOO_MANY_REQUESTS, "Xin vé kết nối quá nhiều lần. Hãy chờ 5 phút.");
            long revision = requests.findByMeetingIdAndUserId(m.getId(), u.getId()).map(r -> r.revision).orElse(-1L);
            byte[] bytes = new byte[32]; random.nextBytes(bytes);
            String value = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            tickets.put(value, new Ticket(code, name, jwt, revision)); return value;
        });
    }
    public Ticket consumeTicket(String value, String code) {
        Ticket ticket = value == null ? null : tickets.asMap().remove(value);
        if (ticket == null || !ticket.room().equals(code))
            throw error(HttpStatus.UNAUTHORIZED, "Vé kết nối không hợp lệ hoặc đã hết hạn.");
        tx.executeWithoutResult(s -> {
            Meeting m = room(code); User u = account(ticket.name()); requireAdmission(m, u);
            long revision = requests.findByMeetingIdAndUserId(m.getId(), u.getId()).map(r -> r.revision).orElse(-1L);
            if (revision != ticket.revision()) throw error(HttpStatus.FORBIDDEN, "Quyền tham gia đã thay đổi.");
        });
        return ticket;
    }
    public void revoke(Meeting m, Long userId) {
        requests.findByMeetingIdAndUserId(m.getId(), userId).ifPresent(r -> {
            r.status = "CANCELLED"; r.revision++; requests.save(r);
        });
    }
    public void disconnected(String code, Long userId) {
        tx.executeWithoutResult(s -> {
            Meeting m = room(code);
            requests.findByMeetingIdAndUserId(m.getId(), userId).ifPresent(r -> {
                r.expiresAt = Instant.now().plusSeconds(30); requests.save(r);
            });
        });
    }
    public void checkConnection(String code, String name) {
        tx.executeWithoutResult(s -> { Meeting m = room(code); User u = account(name); requireAdmission(m, u); });
    }
    private void validatePasscode(String value, boolean setting) {
        if (value != null && (value.length() > 64 || value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72
                || setting && !value.isEmpty() && value.length() < 6))
            throw error(HttpStatus.BAD_REQUEST, "Mật mã cần 6–64 ký tự khi thiết lập và không quá 72 byte UTF-8.");
    }
}
