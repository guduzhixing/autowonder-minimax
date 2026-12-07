package com.aliyun.autowonder.aiusage.minimax;

import com.aliyun.autowonder.access.RequireWorkspaceAccess;
import com.aliyun.autowonder.access.WorkspaceAccessLevel;
import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxPlanTestRequest;
import com.aliyun.autowonder.aiusage.minimax.dto.MiniMaxPlanUsageVO;
import com.aliyun.autowonder.common.error.BizException;
import com.aliyun.autowonder.common.error.ErrorCode;
import com.aliyun.autowonder.common.result.Result;
import com.aliyun.autowonder.context.AutoWonderContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/ai-usage/minimax-plan")
@RequireWorkspaceAccess(
        value = WorkspaceAccessLevel.READ_ONLY,
        action = "查看AI用量",
        actionKey = "access.action.view_ai_usage")
public class MiniMaxPlanUsageController {

    private final MiniMaxPlanUsageService usageService;

    public MiniMaxPlanUsageController(MiniMaxPlanUsageService usageService) {
        this.usageService = usageService;
    }

    @GetMapping
    public Result<MiniMaxPlanUsageVO> getUsage(
            @RequestParam(value = "refresh", defaultValue = "false") boolean refresh) {
        return Result.ok(usageService.getUsage(currentWorkspaceId(), refresh));
    }

    @PostMapping("/test")
    @RequireWorkspaceAccess(
            value = WorkspaceAccessLevel.ADMIN,
            action = "管理系统设置",
            actionKey = "access.action.manage_system_settings")
    public Result<MiniMaxPlanUsageVO> testConnection(
            @RequestBody(required = false) MiniMaxPlanTestRequest request) {
        return Result.ok(usageService.testConnection(currentWorkspaceId(), request));
    }

    private long currentWorkspaceId() {
        Long workspaceId = AutoWonderContext.get().getCurrentWorkspaceId();
        if (workspaceId == null) {
            throw new BizException(ErrorCode.WORKSPACE_NOT_MEMBER);
        }
        return workspaceId;
    }
}
