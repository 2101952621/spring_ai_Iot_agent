package com.ai.server.model.dto;

import java.util.List;

/**
 * 多任务执行结果载体 — 各专业 Agent 完成子任务后，交由汇总智能体整合的原始素材
 *
 * @param intent    子任务意图类型（对应 AgentTypeEnum 的 agentName，如 SYSTEM_CONTROL / MAP）
 * @param subQuery  子任务描述（拆分器生成的独立完整诉求）
 * @param content   专业 Agent 的完整回复文本
 * @param cardHints 该子任务执行期间界面已自动展示的卡片类型说明（供汇总智能体引导用户查看，避免复述卡片内容）
 */
public record SubTaskResult(String intent, String subQuery, String content, List<String> cardHints) {
}
