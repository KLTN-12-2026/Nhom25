package org.example.meetingbe.service.schedule;

import jakarta.mail.MessagingException;
import org.example.meetingbe.dto.ScheduleDto;
import org.example.meetingbe.model.Schedule;
import org.example.meetingbe.model.User;
import org.example.meetingbe.repository.IScheduleRepo;
import org.example.meetingbe.repository.IUserRepo;
import org.example.meetingbe.service.mailSender.MailRegister;
import org.example.meetingbe.service.meeting.IMeetingService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class ScheduleService implements IScheduleService {
    @Autowired
    private IScheduleRepo scheduleRepo;
    @Autowired
    private IUserRepo userRepo;
    @Autowired
    private MailRegister mailRegister;
    @Autowired
    private IMeetingService meetingService;
    @org.springframework.beans.factory.annotation.Value("${PUBLIC_APP_URL:http://localhost:4200}")
    private String publicUrl;
    @Override
    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public Schedule addNewSchedule(ScheduleDto schedule, String userName) throws MessagingException {
        User user = userRepo.lockRewardUserByName(userName).orElseThrow(() ->
                new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.UNAUTHORIZED));
        String fingerprint = fingerprint(user, schedule);
        if (schedule.getRequestId() != null) {
            var previous = scheduleRepo.findByRequestId(schedule.getRequestId());
            if (previous.isPresent()) {
                Schedule saved = previous.get();
                if (!saved.getUser().getId().equals(user.getId()) || !fingerprint.equals(saved.getRequestFingerprint()))
                    throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,
                            "Mã yêu cầu đã được dùng với nội dung khác.");
                return saved;
            }
        }
        Schedule newSchedule = new Schedule();
        newSchedule.setRequestId(schedule.getRequestId());
        newSchedule.setRequestFingerprint(fingerprint);
        newSchedule.setCreateAt(java.time.LocalDateTime.now());
        newSchedule.setTitle(schedule.getTitle());
        newSchedule.setScheduleTime(schedule.getCreateAt());
        newSchedule.setUser(user);
        String roomCode = meetingService.createRoomSchedule(user.getId(), schedule);
        String roomLink = publicUrl.replaceAll("/+$", "") + "/pages/components/meeting-room/" + roomCode;
        scheduleRepo.saveAndFlush(newSchedule);
        mailRegister.sendSchedule(schedule.getEmail(), schedule.getTitle(), schedule.getCreateAt(), roomLink);
        return newSchedule;
    }
    private String fingerprint(User user, ScheduleDto schedule) {
        try {
            String payload = user.getId() + "\n" + schedule.getTitle() + "\n" + schedule.getEmail() + "\n" + schedule.getCreateAt();
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
