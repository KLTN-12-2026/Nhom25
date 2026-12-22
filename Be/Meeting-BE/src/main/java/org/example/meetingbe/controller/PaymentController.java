package org.example.meetingbe.controller;

import jakarta.mail.MessagingException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.example.meetingbe.dto.MonthlyTotalDTO;
import org.example.meetingbe.model.Payment;
import org.example.meetingbe.repository.IPaymentRepo;
import org.example.meetingbe.service.mailSender.MailRegister;
import org.example.meetingbe.service.payment.IPaymentService;
import org.example.meetingbe.service.user.IUserService;
import org.example.meetingbe.service.vnpay.VNPayService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/payment")
@CrossOrigin(origins = "http://localhost:4200/", allowedHeaders = "*")
public class PaymentController {
    @Autowired
    private IPaymentService paymentService;
    @Autowired
    private VNPayService vnPayService;
    @Autowired
    private IUserService userService;
    @Autowired private org.example.meetingbe.security.AccountAccess access;
    @Autowired private org.example.meetingbe.service.payment.PaymentOrderService orders;
    @Autowired private org.example.meetingbe.service.vip.VipPolicy policy;
    @Autowired private IPaymentRepo paymentOrders;
    public record Checkout(@jakarta.validation.constraints.NotBlank String planCode) {}
    @PostMapping("/checkout")
    public Map<String,String> checkout(@jakarta.validation.Valid @RequestBody Checkout body,org.springframework.security.core.Authentication auth) {
        if(!org.example.meetingbe.service.vip.VipPolicy.PLAN.equals(body.planCode()))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,"Gói VIP không tồn tại.");
        return Map.of("redirectUrl",orders.begin(access.current(auth),"VIP"));
    }
    @GetMapping("/ipn")
    public Map<String,String> ipn(HttpServletRequest request) {
        try {var result=orders.process(request);return Map.of("RspCode",result.code(),"Message",result.message());}
        catch(RuntimeException error){return Map.of("RspCode","99","Message","Temporary processing error");}
    }
    @GetMapping("/status")
    public Map<String,Object> status(@RequestParam String reference,org.springframework.security.core.Authentication auth) {
        Payment order=paymentOrders.findByReference(reference).orElseThrow(()->new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND));
        access.own(auth,order.getUser().getId());
        String state=order.getPaymentState();
        if("PENDING".equals(state) && order.getExpiresAt().isBefore(java.time.LocalDateTime.now()))state="EXPIRED";
        return Map.of("reference",reference,"state",state,"amountVnd",order.getAmountVnd()==null?order.getTotal().longValue():order.getAmountVnd());
    }

    @GetMapping("/revenue")//Tong doanh thu
    public Double getTotalRevenue(){
        return paymentService.getTotalRevenue();
    }
        @GetMapping("/countSuccessful")//Dem so giao dich thanh cong
    public int countSuccessfulPayments(@RequestParam("Year") int year){
        return paymentService.countSuccessfulPayments(year).intValue();
    }
    @GetMapping("/revenue/total")//Tong doanh thu theo nam
    public Double getRevenueBetween(@RequestParam("year") int year) {
        return paymentService.getTotalRevenueByYear(year);
    }
    @GetMapping("/revenue/getByYear") // danh sach thanh toan theo nam
    public List<MonthlyTotalDTO> getRevenueByYear(@RequestParam(name = "year") int year) {
        return paymentService.getRevenueByYear(year);
    }

    @GetMapping("/total-spent")//tong chi tieu cua 1 user
    public Double getTotalSpentByUser(@RequestParam Long userId, org.springframework.security.core.Authentication auth) {
        access.own(auth, userId);
        return paymentService.getTotalSpentByUser(userId);
    }

    @GetMapping("/years")
    public List<Integer> getRegistrationYears() {
        return paymentService.getAllYears();
    }

    @PostMapping("/submitOrder")
    public ResponseEntity<Map<String, String>> submidOrder(HttpServletRequest request,
                                                           @RequestParam(value = "amount", required=false) Integer orderTotal,
                                                           @RequestParam("orderInfo") String orderInfo,
                                                           @RequestParam("userName") String userName,
                                                           org.springframework.security.core.Authentication auth){
        userName = access.current(auth).getUserName();
        if ((orderTotal != null && orderTotal.longValue() != policy.price) || orderInfo.length() > 200 || orderInfo.contains("|userName="))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,
                    "Thông tin gói thanh toán không hợp lệ.");
        String modifiedOrderInfo = orderInfo + "|userName=" + userName;
        String vnpayUrl = orders.begin(access.current(auth), orderInfo);
        Map<String, String> response = new HashMap<>();
        response.put("redirectUrl", vnpayUrl);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/vnpay-payment")
    public ResponseEntity<Boolean> GetMapping(HttpServletRequest request) throws MessagingException {
        return ResponseEntity.ok(orders.confirmed(request));
    }

}
