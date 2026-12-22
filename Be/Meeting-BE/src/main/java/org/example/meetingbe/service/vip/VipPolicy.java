package org.example.meetingbe.service.vip;

import org.example.meetingbe.model.User;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** One authoritative catalogue shared by checkout, room limits and feature checks. */
@Component
public class VipPolicy {
    public static final String PLAN = "VIP_30_DAYS";
    public static final int FREE_ROOM_MINUTES=40, VIP_ROOM_MINUTES=120;
    @Value("${vip.plan.price-vnd:49000}") public long price = 49000;
    @Value("${vip.plan.days:30}") public int days = 30;
    @Value("${vip.ai.free-daily:3}") public int freeChat = 3;
    @Value("${vip.ai.vip-daily:15}") public int vipChat = 15;
    @Value("${vip.summary.free-30-days:1}") public int freeSummary = 1;
    @Value("${vip.summary.vip-30-days:5}") public int vipSummary = 5;
    @Value("${vip.ai.global-daily-limit:50}") public int globalDailyLimit = 50;
    public static int roomMinutes(User user) { return Boolean.TRUE.equals(user.getVip()) ? VIP_ROOM_MINUTES : FREE_ROOM_MINUTES; }
}
