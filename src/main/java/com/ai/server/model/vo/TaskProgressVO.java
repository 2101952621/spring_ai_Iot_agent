package com.ai.server.model.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 子任务进度事件载体 — 多任务模式下随 TASK_START / TASK_END 事件下发
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TaskProgressVO {

    /**
     * 当前子任务序号（从 1 开始）
     */
    private int index;

    /**
     * 子任务总数
     */
    private int total;

    /**
     * 子任务意图类型
     */
    private String intent;

    /**
     * 子任务描述
     */
    private String subQuery;

    /**
     * 子任务状态
     */
    private String status;
    private String statusText;
}
