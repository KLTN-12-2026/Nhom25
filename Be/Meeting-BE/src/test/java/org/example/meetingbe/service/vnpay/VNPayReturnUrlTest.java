package org.example.meetingbe.service.vnpay;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class VNPayReturnUrlTest {
    @Test void rejectsUnconfiguredCheckout() {
        assertThrows(ResponseStatusException.class, () -> new VNPayService().createOrder(49000, "VIP"));
    }
    @Test void liveRequiresSeparateKeysAndUsesOnlyProductionGateway() {
        var env=new org.springframework.mock.env.MockEnvironment().withProperty("VNPAY_MODE","live")
            .withProperty("VNPAY_HASH_SECRET","sandbox-only").withProperty("VNPAY_TMN_CODE","TEST1234")
            .withProperty("VNPAY_LIVE_PAY_URL","https://pay.vnpay.vn/vpcpay.html")
            .withProperty("VNPAY_LIVE_RETURN_URL","https://meeting.example.test/pages/components/result-pay");
        var service=new VNPayService();
        service.configure(env);
        assertThrows(ResponseStatusException.class,()->service.createOrder(49000,"VIP"));
        service.configure(env.withProperty("VNPAY_LIVE_TMN_CODE","DEMO1234").withProperty("VNPAY_LIVE_HASH_SECRET","fake-live"));
        assertTrue(service.createOrder(49000,"VIP").startsWith("https://pay.vnpay.vn/vpcpay.html?"));
    }
    @Test void defaultsToLocalFrontend() {
        assertEquals("http://localhost:4200/pages/components/result-pay", new VNPayService().returnUrl());
    }
    @Test void derivesReturnUrlFromForwardedOriginAndNormalizesTrailingSlash() {
        var service = new VNPayService();
        ReflectionTestUtils.setField(service, "publicAppUrl", "https://meeting.example.test/");
        assertEquals("https://meeting.example.test/pages/components/result-pay", service.returnUrl());
    }
    @Test void explicitReturnUrlTakesPrecedenceAndIsIncludedInTheSignedOrder() {
        var service = new VNPayService();
        ReflectionTestUtils.setField(service, "configuredReturnUrl", "https://public.example.test/pages/components/result-pay");
        assertEquals("https://public.example.test/pages/components/result-pay", service.returnUrl());
        service.configure(new org.springframework.mock.env.MockEnvironment().withProperty("VNPAY_MODE","sandbox")
                .withProperty("VNPAY_TMN_CODE","TEST1234").withProperty("VNPAY_HASH_SECRET","test-only"));
        assertTrue(service.createOrder(1000000, "Synthetic order", "synthetic-reference")
                .contains("vnp_ReturnUrl=https%3A%2F%2Fpublic.example.test%2Fpages%2Fcomponents%2Fresult-pay"));
    }
    @Test void rejectsMalformedOrUnsafeReturnUrls() {
        for (String value : new String[]{"javascript:alert(1)", "https://", "http://public.example.test/callback",
                "https://user:password@example.test/callback", "https://example.test/callback?x=1", "https://example.test/#fragment"}) {
            var service = new VNPayService();
            ReflectionTestUtils.setField(service, "configuredReturnUrl", value);
            assertThrows(ResponseStatusException.class, service::returnUrl);
        }
    }
}
