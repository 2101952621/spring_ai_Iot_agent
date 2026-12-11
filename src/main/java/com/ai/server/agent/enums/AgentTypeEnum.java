package com.ai.server.agent.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Objects;

/**
 * 智能体类型枚举
 */
@Getter
@AllArgsConstructor
public enum AgentTypeEnum {

    /**
     * 路由智能体 — 负责意图识别与分发
     */
    ROUTE("ROUTE", "正在分析您的请求"),

    /**
     * 推荐智能体 — 设备推荐（RAG + Tool Calling）
     */
    RECOMMEND("RECOMMEND", "正在为您推荐设备"),

    /**
     * 知识库智能体 — 纯知识问答
     */
    KNOWLEDGE("KNOWLEDGE", "正在解答您的疑问"),

    /**
     * 网页功能打开智能体 — 一键打开网页功能（Tool Calling + CARD 事件）
     */
    WEB_OPEN("WEB_OPEN", "正在查找功能页面"),

    /**
     * 系统控制智能体 — 系统操作（日志清理、日志导出、设备重启等）
     */
    SYSTEM_CONTROL("SYSTEM_CONTROL", "正在执行系统操作"),

    /**
     * 地图出行智能体 — 高德地图 MCP 服务（天气、地点搜索、路线规划等）
     */
    MAP("MAP", "正在查询地图出行信息"),

    /**
     * 兜底智能体 — 处理所有未匹配的请求
     */
    FALLBACK("FALLBACK", "正在处理您的请求");

    private final String agentName;

    /**
     * 面向用户的进度提示文案（多任务模式下随 TASK_START 事件下发，
     * 供前端渲染自然语言进度，避免直接暴露"任务 N/M"等内部表述）
     */
    private final String progressText;

    /**
     * 根据名称字符串匹配枚举值
     */
    public static AgentTypeEnum agentNameOf(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        for (AgentTypeEnum value : values()) {
            if (Objects.equals(value.agentName, name.trim())) {
                return value;
            }
        }
        return null;
    }
}
