package com.ai.server.agent.orchestrator;

import com.ai.server.agent.enums.AgentTypeEnum;
import com.ai.server.config.SystemConstant;
import com.ai.server.model.dto.SubTask;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 任务拆分器 — 将用户输入拆分为有序子任务列表
 * 职责：
 *   1. 调用 LLM（routeChatClient，无记忆/无工具，保证快速纯净）进行任务拆分 + 意图分类
 *   2. 解析 JSON 数组输出，过滤无效意图，保持用户表达顺序
 */
@Slf4j
@Component
public class TaskSplitter {

    private final ChatClient routeChatClient;
    private final ObjectMapper objectMapper;

    public TaskSplitter(@Qualifier("routeChatClient") ChatClient routeChatClient,
                        ObjectMapper objectMapper) {
        this.routeChatClient = routeChatClient;
        this.objectMapper = objectMapper;
    }

    /**
     * 拆分用户输入为有序子任务列表
     *
     * @param question 用户原始输入
     * @return 有序子任务列表；空列表表示需要走兜底路由
     */
    public List<SubTask> split(String question) {
        String content;
        try {
            content = routeChatClient.prompt()
                    .system(SystemConstant.TASK_SPLITTER)
                    .user(question)
                    .call()
                    .content();
            log.info("任务拆分结果: question={}, result={}", question, content);
        } catch (Exception e) {
            log.error("任务拆分调用失败: question={}, error={}", question, e.getMessage(), e);
            return List.of();
        }
        return parse(content);
    }

    /**
     * 解析子任务列表
     */
    private List<SubTask> parse(String content) {
        String json = extractJsonArray(content);
        if (json == null) {
            return List.of();
        }
        List<SubTask> tasks;
        try {
            tasks = objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (Exception e) {
            log.warn("任务拆分结果解析失败: content={}, error={}", content, e.getMessage());
            return List.of();
        }
        if (tasks == null || tasks.isEmpty()) {
            return List.of();
        }
        List<SubTask> validTasks = new ArrayList<>(tasks.size());
        for (SubTask task : tasks) {
            if (task == null || task.getSubQuery() == null || task.getSubQuery().isBlank()) {
                continue;
            }
            AgentTypeEnum type = AgentTypeEnum.agentNameOf(task.getIntent());
            if (type == null || type == AgentTypeEnum.ROUTE || type == AgentTypeEnum.FALLBACK) {
                log.warn("子任务意图无效，已过滤: intent={}, subQuery={}", task.getIntent(), task.getSubQuery());
                continue;
            }
            task.setIntent(type.getAgentName());
            task.setSubQuery(task.getSubQuery().trim());
            validTasks.add(task);
        }
        return validTasks;
    }

    /**
     * 从 LLM 输出中提取 JSON 数组（兼容 markdown 代码块等噪音包裹）
     */
    private String extractJsonArray(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }
        int start = content.indexOf('[');
        int end = content.lastIndexOf(']');
        if (start < 0 || end <= start) {
            return null;
        }
        return content.substring(start, end + 1);
    }
}
