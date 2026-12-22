package org.example.meetingbe.service.payment;

import jakarta.servlet.http.HttpServletRequest;
import org.example.meetingbe.model.*;
import org.example.meetingbe.repository.*;
import org.example.meetingbe.service.vnpay.VNPayService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.UUID;
import org.example.meetingbe.service.vip.*;

@Service
public class PaymentOrderService {
    private final IPaymentRepo payments;
    private final IUserRepo users;
    private final VNPayService gateway;
    private final VipPolicy policy; private final VipEntitlementService vip;
    public PaymentOrderService(IPaymentRepo payments,IUserRepo users,VNPayService gateway,VipPolicy policy,VipEntitlementService vip) {
        this.payments=payments;this.users=users;this.gateway=gateway;this.policy=policy;this.vip=vip;
    }
    @Transactional
    public String begin(User user, String description) {
        user=users.lockRewardUser(user.getId()).orElseThrow();
        if(user.isLegacyVip())throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Tài khoản đã có VIP không thời hạn từ hệ thống cũ.");
        if(policy.price<5000 || policy.price>Integer.MAX_VALUE || policy.days<1 || policy.days>365)
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,"Cấu hình gói VIP không hợp lệ.");
        Payment order = new Payment((double)policy.price, false, LocalDateTime.now(), user);
        order.setAmountVnd(policy.price);order.setPlanCode(VipPolicy.PLAN);order.setPlanDays(policy.days);
        order.setPaymentState("PENDING");order.setExpiresAt(order.getCreateAt().plusMinutes(15));
        order.setReference(UUID.randomUUID().toString().replace("-", ""));
        payments.save(order);
        return gateway.createOrder((int)policy.price,"DTU MEET VIP "+policy.days+" ngay",order.getReference());
    }
    @Transactional
    public Receipt process(HttpServletRequest request) {
        int result=gateway.orderReturn(request);
        if(result<0)return new Receipt("97","Invalid signature",false);
        Payment order = payments.findOrder(request.getParameter("vnp_TxnRef")).orElse(null);
        if (order == null) return new Receipt("01","Order not found",false);
        try {
            long amount=order.getAmountVnd()!=null?order.getAmountVnd():java.math.BigDecimal.valueOf(order.getTotal()).longValueExact();
            if(Long.parseLong(request.getParameter("vnp_Amount"))!=Math.multiplyExact(amount,100L))return new Receipt("04","Invalid amount",false);
        } catch(RuntimeException e){return new Receipt("04","Invalid amount",false);}
        if(Boolean.TRUE.equals(order.getStatus()))return new Receipt("02","Already confirmed",true);
        if(result==0) {
            order.setPaymentState("24".equals(request.getParameter("vnp_ResponseCode"))?"CANCELLED":"FAILED");payments.save(order);
            return new Receipt("00","Failure recorded",false);
        }
        String transaction=request.getParameter("vnp_TransactionNo");
        String value=request.getParameter("vnp_PayDate");
        if(transaction==null || transaction.isBlank() || transaction.length()>80 || "0".equals(transaction) || value==null)
            return new Receipt("99","Missing transaction details",false);
        LocalDateTime paid;
        try {paid=LocalDateTime.parse(value,java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));}
        catch(RuntimeException e){return new Receipt("99","Invalid payment date",false);}
        if(paid.isAfter(order.getExpiresAt()) || paid.isBefore(order.getCreateAt().minusMinutes(1)) || paid.isAfter(LocalDateTime.now().plusMinutes(5))) {
            order.setPaymentState("EXPIRED");payments.save(order);return new Receipt("02","Order expired",false);
        }
        User owner=users.lockRewardUser(order.getUser().getId()).orElseThrow();
        if(Boolean.TRUE.equals(owner.getStatus()))return new Receipt("99","Account blocked",false);
        if(order.getPlanCode()==null) {owner.setVip(true);users.save(owner);} // Keep terms of old pending orders.
        else vip.grant(owner.getId(),order.getPlanDays(),"PAYMENT","payment:"+order.getReference());
        order.setProviderTransaction(transaction);
        order.setStatus(true);order.setPaymentState("SUCCESS");order.setCompletedAt(java.time.Instant.now());payments.save(order);
        return new Receipt("00","Confirm success",true);
    }
    public record Receipt(String code,String message,boolean success) {}
    @Transactional(readOnly=true)
    public boolean confirmed(HttpServletRequest request) {
        if (gateway.orderReturn(request) != 1) return false;
        return payments.findByReference(request.getParameter("vnp_TxnRef"))
                .map(order -> Boolean.TRUE.equals(order.getStatus())).orElse(false);
    }
}
