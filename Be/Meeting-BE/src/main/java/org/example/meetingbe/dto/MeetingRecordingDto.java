package org.example.meetingbe.dto;

public class MeetingRecordingDto {
    @jakarta.validation.constraints.NotBlank
    @jakarta.validation.constraints.Size(max = 2048)
    @jakarta.validation.constraints.Pattern(regexp = "https://[^\\s]+")
    private String recordUrl;
    private String uploadAt;
    @jakarta.validation.constraints.NotNull
    private Long meetingId;

    public String getRecordUrl() {
        return recordUrl;
    }

    public void setRecordUrl(String recordUrl) {
        this.recordUrl = recordUrl;
    }

    public Long getMeetingId() {
        return meetingId;
    }

    public void setMeetingId(Long meetingId) {
        this.meetingId = meetingId;
    }

    public String getUploadAt() {
        return uploadAt;
    }

    public void setUploadAt(String uploadAt) {
        this.uploadAt = uploadAt;
    }
}
