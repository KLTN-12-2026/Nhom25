package org.example.meetingbe.dto;

import java.time.LocalDateTime;

public class ScheduleDto {
    @jakarta.validation.constraints.Pattern(regexp = "[a-zA-Z0-9-]{16,64}")
    private String requestId;
    public String getRequestId() { return requestId; }
    public void setRequestId(String requestId) { this.requestId = requestId; }
    @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Email
    private String email;
    @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 50)
    private String title;
    @jakarta.validation.constraints.NotNull @jakarta.validation.constraints.Future
    private LocalDateTime createAt;
    private String userName;
    public ScheduleDto() {}

    public ScheduleDto(String email, String title, LocalDateTime createAt, String userName) {
        this.email = email;
        this.title = title;
        this.createAt = createAt;
        this.userName = userName;
    }

    public String getUserName() {
        return userName;
    }

    public void setUserName(String userName) {
        this.userName = userName;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public LocalDateTime getCreateAt() {
        return createAt;
    }

    public void setCreateAt(LocalDateTime createAt) {
        this.createAt = createAt;
    }
}
