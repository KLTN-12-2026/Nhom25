package org.example.meetingbe.service.payment;

import jakarta.servlet.http.HttpServletRequest;
import org.example.meetingbe.model.*;
import org.example.meetingbe.repository.*;
import org.example.meetingbe.service.vnpay.VNPayService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.UUID;

@Service
public class PaymentOrderService {
    private final IPaymentRepo payments;
    private final IUserRepo users;
    private final VNPayService gateway;
    public PaymentOrderService(IPaymentRepo payments, IUserRepo users, VNPayService gateway) {
        this.payments = payments; this.users = users; this.gateway = gateway;
    }
    @Transactional
    public String begin(User user, String description) {
        Payment order = new Payment(1000000d, false, LocalDateTime.now(), user);
        order.setReference(UUID.randomUUID().toString().replace("-", ""));
        payments.save(order);
        return gateway.createOrder(1000000, description + "|userName=" + user.getUserName(), order.getReference());
    }
    @Transactional
    public boolean complete(HttpServletRequest request) {
        if (gateway.orderReturn(request) != 1) return false;
        Payment order = payments.findOrder(request.getParameter("vnp_TxnRef")).orElse(null);
        if (order == null) return false;
        try {
            if (Long.parseLong(request.getParameter("vnp_Amount")) != Math.round(order.getTotal() * 100)) return false;
        } catch (RuntimeException e) { return false; }
        if (Boolean.TRUE.equals(order.getStatus())) return true;
        if (order.getCreateAt().plusMinutes(15).isBefore(LocalDateTime.now())) return false;
        User user = order.getUser();
        if (user == null || Boolean.TRUE.equals(user.getStatus())) return false;
        user.setVip(true); users.save(user);
        order.setStatus(true); payments.save(order);
        return true;
    }
}
