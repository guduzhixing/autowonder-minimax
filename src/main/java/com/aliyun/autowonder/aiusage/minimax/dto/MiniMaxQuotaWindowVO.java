package com.aliyun.autowonder.aiusage.minimax.dto;

import lombok.Data;

@Data
public class MiniMaxQuotaWindowVO {

    private Long total;
    private Long used;
    private Long remaining;
    private Double usedPercent;
    private Double remainingPercent;
    private Long startTime;
    private Long endTime;
    private Long remainsMs;
    private Long resetAt;
    private boolean limited;
    private String status;

    public MiniMaxQuotaWindowVO copy() {
        MiniMaxQuotaWindowVO clone = new MiniMaxQuotaWindowVO();
        clone.setTotal(total);
        clone.setUsed(used);
        clone.setRemaining(remaining);
        clone.setUsedPercent(usedPercent);
        clone.setRemainingPercent(remainingPercent);
        clone.setStartTime(startTime);
        clone.setEndTime(endTime);
        clone.setRemainsMs(remainsMs);
        clone.setResetAt(resetAt);
        clone.setLimited(limited);
        clone.setStatus(status);
        return clone;
    }
}
