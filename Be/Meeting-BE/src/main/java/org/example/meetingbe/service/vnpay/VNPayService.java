package org.example.meetingbe.service.vnpay;

import jakarta.servlet.http.HttpServletRequest;
import org.example.meetingbe.config.VNPayConfig;
import org.springframework.stereotype.Service;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;

@Service
@org.springframework.context.annotation.PropertySource(value="file:${user.home}/.dtu-meet/vnpay.properties", ignoreResourceNotFound=true)
public class VNPayService {
    private String terminal = "";
    private String secret = "";
    private String payUrl = "";
    private boolean live;

    @org.springframework.beans.factory.annotation.Autowired
    void configure(org.springframework.core.env.Environment env) {
        String mode = env.getProperty("VNPAY_MODE", "disabled");
        live = "live".equalsIgnoreCase(mode);
        if (live) {
            terminal = env.getProperty("VNPAY_LIVE_TMN_CODE", "").trim();
            secret = env.getProperty("VNPAY_LIVE_HASH_SECRET", "").trim();
            payUrl = env.getProperty("VNPAY_LIVE_PAY_URL", "").trim();
            configuredReturnUrl = env.getProperty("VNPAY_LIVE_RETURN_URL", "").trim();
            if (!payUrl.equals("https://pay.vnpay.vn/vpcpay.html")
                    || !configuredReturnUrl.startsWith("https://")
                    || terminal.equalsIgnoreCase(env.getProperty("VNPAY_TMN_CODE", "").trim())
                    || secret.equals(env.getProperty("VNPAY_HASH_SECRET", ""))) {
                secret = "";
            }
        } else if ("sandbox".equalsIgnoreCase(mode)) {
            terminal = env.getProperty("VNPAY_TMN_CODE", "").trim();
            secret = env.getProperty("VNPAY_HASH_SECRET", "").trim();
            payUrl = VNPayConfig.vnp_PayUrl;
        }
    }

    @org.springframework.beans.factory.annotation.Value("${VNPAY_RETURN_URL:}")
    private String configuredReturnUrl = "";
    @org.springframework.beans.factory.annotation.Value("${PUBLIC_APP_URL:http://localhost:4200}")
    private String publicAppUrl = "http://localhost:4200";

    String returnUrl() {
        String value = configuredReturnUrl.isBlank()
                ? publicAppUrl.trim().replaceAll("/+$", "") + "/pages/components/result-pay"
                : configuredReturnUrl.trim();
        try {
            java.net.URI uri = java.net.URI.create(value);
            boolean local = "localhost".equalsIgnoreCase(uri.getHost()) || "127.0.0.1".equals(uri.getHost());
            if (uri.getHost() == null || uri.getUserInfo() != null || uri.getRawQuery() != null
                    || uri.getRawFragment() != null || !("https".equalsIgnoreCase(uri.getScheme())
                    || local && "http".equalsIgnoreCase(uri.getScheme()))) throw new IllegalArgumentException();
            return value;
        } catch (IllegalArgumentException error) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                    "Cấu hình URL trả về VNPay không hợp lệ. Kiểm tra VNPAY_RETURN_URL hoặc PUBLIC_APP_URL.");
        }
    }
    public String createOrder(int total, String orderInfor){
        return createOrder(total, orderInfor, java.util.UUID.randomUUID().toString().replace("-", ""));
    }
    public String createOrder(int total, String orderInfor, String reference){
        String vnp_Version = "2.1.0";
        String vnp_Command = "pay";
        String vnp_TxnRef = reference;
        String vnp_IpAddr = "127.0.0.1";
        if (secret.isBlank() || terminal.isBlank() || payUrl.isBlank())
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                    "VNPay chưa sẵn sàng. Vui lòng liên hệ quản trị viên.");
        String vnp_TmnCode = terminal;
        String orderType = "order-type";

        Map<String, String> vnp_Params = new HashMap<>();
        vnp_Params.put("vnp_Version", vnp_Version);
        vnp_Params.put("vnp_Command", vnp_Command);
        vnp_Params.put("vnp_TmnCode", vnp_TmnCode);
        vnp_Params.put("vnp_Amount", String.valueOf(Math.multiplyExact((long) total, 100)));
        vnp_Params.put("vnp_CurrCode", "VND");

        vnp_Params.put("vnp_TxnRef", vnp_TxnRef);
        vnp_Params.put("vnp_OrderInfo", orderInfor);
        vnp_Params.put("vnp_OrderType", orderType);

        String locate = "vn";
        vnp_Params.put("vnp_Locale", locate);

        vnp_Params.put("vnp_ReturnUrl", returnUrl());
        vnp_Params.put("vnp_IpAddr", vnp_IpAddr);

        Calendar cld = Calendar.getInstance(TimeZone.getTimeZone("Asia/Ho_Chi_Minh"));
        SimpleDateFormat formatter = new SimpleDateFormat("yyyyMMddHHmmss");
        formatter.setTimeZone(cld.getTimeZone());
        String vnp_CreateDate = formatter.format(cld.getTime());
        vnp_Params.put("vnp_CreateDate", vnp_CreateDate);

        cld.add(Calendar.MINUTE, 15);
        String vnp_ExpireDate = formatter.format(cld.getTime());
        vnp_Params.put("vnp_ExpireDate", vnp_ExpireDate);

        List fieldNames = new ArrayList(vnp_Params.keySet());
        Collections.sort(fieldNames);
        StringBuilder hashData = new StringBuilder();
        StringBuilder query = new StringBuilder();
        Iterator itr = fieldNames.iterator();
        while (itr.hasNext()) {
            String fieldName = (String) itr.next();
            String fieldValue = (String) vnp_Params.get(fieldName);
            if ((fieldValue != null) && (fieldValue.length() > 0)) {
                //Build hash data
                hashData.append(fieldName);
                hashData.append('=');
                try {
                    hashData.append(URLEncoder.encode(fieldValue, StandardCharsets.US_ASCII.toString()));
                    //Build query
                    query.append(URLEncoder.encode(fieldName, StandardCharsets.US_ASCII.toString()));
                    query.append('=');
                    query.append(URLEncoder.encode(fieldValue, StandardCharsets.US_ASCII.toString()));
                } catch (UnsupportedEncodingException e) {
                    e.printStackTrace();
                }
                if (itr.hasNext()) {
                    query.append('&');
                    hashData.append('&');
                }
            }
        }
        String queryUrl = query.toString();
        String vnp_SecureHash = VNPayConfig.hmacSHA512(secret, hashData.toString());
        queryUrl += "&vnp_SecureHash=" + vnp_SecureHash;
        String paymentUrl = payUrl + "?" + queryUrl;
        return paymentUrl;
    }

    public int orderReturn(HttpServletRequest request) {
        if (request.getParameter("vnp_SecureHash") == null || request.getParameter("vnp_TxnRef") == null
                || request.getParameter("vnp_Amount") == null) return -1;
        if (secret.isBlank() || terminal.isBlank() || !terminal.equals(request.getParameter("vnp_TmnCode"))) return -1;
        Map<String,String> fields = new HashMap<>();
        for (String name : request.getParameterMap().keySet()) {
            if (request.getParameterValues(name).length != 1) return -1;
            String value = request.getParameter(name);
            if (value != null && !value.isEmpty()) fields.put(name, URLEncoder.encode(value, StandardCharsets.UTF_8));
        }
        String vnp_SecureHash = request.getParameter("vnp_SecureHash");
        if (fields.containsKey("vnp_SecureHashType")) {
            fields.remove("vnp_SecureHashType");
        }
        if (fields.containsKey("vnp_SecureHash")) {
            fields.remove("vnp_SecureHash");
        }
        String signValue = VNPayConfig.hashAllFields(fields, secret);
        if (!signValue.isEmpty() && signValue.equalsIgnoreCase(vnp_SecureHash)) {
            if ("00".equals(request.getParameter("vnp_TransactionStatus"))
                    && "00".equals(request.getParameter("vnp_ResponseCode"))) {
                return 1;
            } else {
                return 0;
            }
        } else {
            return -1;
        }
    }
}
