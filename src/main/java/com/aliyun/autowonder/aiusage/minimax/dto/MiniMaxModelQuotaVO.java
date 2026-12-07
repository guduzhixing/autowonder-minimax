package com.aliyun.autowonder.aiusage.minimax.dto;

import lombok.Data;

@Data
public class MiniMaxModelQuotaVO {

    private String modelName;
    private MiniMaxQuotaWindowVO interval;
    private MiniMaxQuotaWindowVO weekly;

    public MiniMaxModelQuotaVO copy() {
        MiniMaxModelQuotaVO clone = new MiniMaxModelQuotaVO();
        clone.setModelName(modelName);
        clone.setInterval(interval == null ? null : interval.copy());
        clone.setWeekly(weekly == null ? null : weekly.copy());
        return clone;
    }
}
