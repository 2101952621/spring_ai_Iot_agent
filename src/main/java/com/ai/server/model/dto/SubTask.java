package com.ai.server.model.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 子任务
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SubTask {

    /**
     * 意图类型（对应 AgentTypeEnum 的 agentName，如 SYSTEM_CONTROL / MAP）
     */
    private String intent;

    /**
     * 子任务描述（独立完整、脱离原句也可被理解的用户诉求）
     */
    private String subQuery;
}
