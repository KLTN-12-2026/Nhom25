package org.example.meetingbe.model;

import jakarta.persistence.*;
import org.hibernate.annotations.ColumnDefault;

import java.time.LocalDateTime;

@Entity
public class Payment {
    private Long amountVnd;
    private String planCode;
    private Integer planDays;
    private String paymentState;
    private LocalDateTime expiresAt;
    private java.time.Instant completedAt;
    @Column(unique=true, length=80) private String providerTransaction;
    public Long getAmountVnd() { return amountVnd; }
    public void setAmountVnd(Long value) { amountVnd=value; }
    public String getPlanCode() { return planCode; }
    public void setPlanCode(String value) { planCode=value; }
    public Integer getPlanDays() { return planDays; }
    public void setPlanDays(Integer value) { planDays=value; }
    public String getPaymentState() { return paymentState==null?(Boolean.TRUE.equals(status)?"SUCCESS":"PENDING"):paymentState; }
    public void setPaymentState(String value) { paymentState=value; }
    public LocalDateTime getExpiresAt() { return expiresAt==null?createAt.plusMinutes(15):expiresAt; }
    public void setExpiresAt(LocalDateTime value) { expiresAt=value; }
    public java.time.Instant getCompletedAt() { return completedAt; }
    public void setCompletedAt(java.time.Instant value) { completedAt=value; }
    public String getProviderTransaction() { return providerTransaction; }
    public void setProviderTransaction(String value) { providerTransaction=value; }
    @Column(unique = true, length = 40)
    private String reference;
    public String getReference() { return reference; }
    public void setReference(String value) { reference = value; }
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(columnDefinition = "BIT")
    @ColumnDefault("0")
    private Boolean status;
    @Column(columnDefinition = "DOUBLE")
    private Double total;
    @Column(name = "create_at", columnDefinition = "DATETIME")
    private LocalDateTime createAt;
    @ManyToOne
    @JoinColumn(name = "user_id")
    private User user;

    public Payment(Double total, Boolean status, LocalDateTime createAt, User user) {
        this.total = total;
        this.status = status;
        this.createAt = createAt;
        this.user = user;
    }

    public Payment() {
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Boolean getStatus() {
        return status;
    }

    public void setStatus(Boolean status) {
        this.status = status;
    }

    public Double getTotal() {
        return total;
    }

    public void setTotal(Double total) {
        this.total = total;
    }

    public LocalDateTime getCreateAt() {
        return createAt;
    }

    public void setCreateAt(LocalDateTime createAt) {
        this.createAt = createAt;
    }

    public User getUser() {
        return user;
    }

    public void setUser(User user) {
        this.user = user;
    }
}

