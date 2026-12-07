package com.aliyun.autowonder.aiusage.minimax.dto;

import lombok.Data;

@Data
public class MiniMaxPlanInfoVO {

    private String tierName;
    private String billingCycle;
    private String expiresAt;
    private Integer daysUntilExpiry;

    public MiniMaxPlanInfoVO copy() {
        MiniMaxPlanInfoVO clone = new MiniMaxPlanInfoVO();
        clone.setTierName(tierName);
        clone.setBillingCycle(billingCycle);
        clone.setExpiresAt(expiresAt);
        clone.setDaysUntilExpiry(daysUntilExpiry);
        return clone;
    }
}
