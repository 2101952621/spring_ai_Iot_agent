package com.ai.server.agent.orchestrator;

import com.ai.server.agent.AbstractBaseAgent;
import com.ai.server.agent.BaseAgent;
import com.ai.server.agent.enums.AgentTypeEnum;
import com.ai.server.agent.enums.UserChatEventType;
import com.ai.server.model.dto.SubTask;
import com.ai.server.model.dto.SubTaskResult;
import com.ai.server.model.vo.ChatEventVO;
import com.ai.server.model.vo.TaskProgressVO;
import com.ai.server.service.RedisService;
import com.ai.server.service.ai.AgentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 智能体中央编排器 —  Orchestrator + Strategy Pattern
 * <pre>
 * 执行流程：
 *   1. 会话更新（统一入口，避免重复调用）
 *   2. 任务拆分（TaskSplitter 将用户输入拆分为有序子任务列表）
 *      - 多任务：按用户意图顺序串行执行各子任务 Agent；汇总模式启用时，
 *        各子任务文本结果仅收集不透传，全部完成后由 MultiTaskSummarizer
 *        整合为一段自然的最终答复统一流式输出（不暴露"任务N/M"等内部过程）
 *      - 单任务：直接分发对应 Agent
 *   3. 策略分发（根据意图结果匹配具体 Agent）
 *   4. 流式执行 + 兜底处理
 * </pre>
 */
@Slf4j
@Component
public class AgentOrchestrator {

    /**
     * 多任务执行状态标记（Redis key 前缀），stop 时删除以中断后续未执行的子任务
     */
    private static final String MULTI_TASK_STATUS_KEY_PREFIX = "chat:multi_task_status:";
    private static final long MULTI_TASK_STATUS_TIMEOUT_MINUTES = 10;

    /**
     * Agent 注册表：AgentTypeEnum → BaseAgent 的映射
     */
    private final Map<AgentTypeEnum, BaseAgent> agentRegistry;
    private final BaseAgent routeAgent;
    private final AgentService agentService;
    private final ChatMemory chatMemory;
    private final TaskSplitter taskSplitter;
    private final RedisService redisService;
    private final MultiTaskSummarizer multiTaskSummarizer;

    public AgentOrchestrator(List<BaseAgent> agents,
                             @Lazy AgentService agentService,
                             ChatMemory chatMemory,
                             TaskSplitter taskSplitter,
                             RedisService redisService,
                             MultiTaskSummarizer multiTaskSummarizer) {
        this.agentRegistry = agents.stream()
                .collect(Collectors.toMap(
                        BaseAgent::getAgentType,
                        Function.identity(),
                        (existing, replacement) -> existing,
                        ConcurrentHashMap::new
                ));
        this.routeAgent = agentRegistry.get(AgentTypeEnum.ROUTE);
        this.agentService = agentService;
        this.chatMemory = chatMemory;
        this.taskSplitter = taskSplitter;
        this.redisService = redisService;
        this.multiTaskSummarizer = multiTaskSummarizer;
        log.info("AgentOrchestrator 初始化完成，已注册 {} 个智能体: {}",
                agentRegistry.size(),
                agentRegistry.keySet().stream().map(AgentTypeEnum::getAgentName).toList());
    }

    /**
     * 编排核心入口：任务拆分 → 策略分发 → 流式响应（多任务按意图顺序串行执行并合并）
     */
    public Flux<ChatEventVO> orchestrate(String question, String sessionId, UUID userId) {
        agentService.update(sessionId, question, userId);
        String conversationId = agentService.getConversationId(userId, sessionId);
        chatMemory.add(conversationId, new UserMessage(question));
        log.debug("用户消息已预保存: sessionId={}, conversationId={}", sessionId, conversationId);
        if (routeAgent == null) {
            log.error("路由智能体 (ROUTE) 未注册，无法进行意图识别");
            return fallbackResponse("系统路由服务暂不可用，请稍后再试");
        }
        List<SubTask> subTasks = taskSplitter.split(question);
        if (subTasks.size() > 1) {
            log.info("多任务模式: sessionId={}, taskCount={}, tasks={}", sessionId, subTasks.size(), subTasks);
            return multiTaskStream(subTasks, sessionId, userId, question);
        }
        if (subTasks.size() == 1) {
            SubTask subTask = subTasks.get(0);
            BaseAgent targetAgent = agentRegistry.get(AgentTypeEnum.agentNameOf(subTask.getIntent()));
            if (targetAgent != null) {
                log.info("单任务分发: sessionId={}, targetAgent={}, subQuery={}",
                        sessionId, subTask.getIntent(), subTask.getSubQuery());
                return targetAgent.processStream(subTask.getSubQuery(), sessionId, userId);
            }
            log.warn("子任务意图 {} 未注册对应 Agent，转兜底路由: sessionId={}", subTask.getIntent(), sessionId);
        }
        return defaultProcessTask(question, sessionId, userId);
    }

    private Flux<ChatEventVO> defaultProcessTask(String question, String sessionId, UUID userId) {
        String intentResult;
        try {
            intentResult = routeAgent.process(question, sessionId, userId);
            log.info("意图识别结果: sessionId={}, result={}", sessionId, intentResult);
        } catch (Exception e) {
            log.error("意图识别失败: sessionId={}, error={}", sessionId, e.getMessage(), e);
            return fallbackResponse("服务器暂时无响应，请稍后再试！");
        }
        AgentTypeEnum targetType = AgentTypeEnum.agentNameOf(intentResult);
        if (targetType != null) {
            BaseAgent targetAgent = agentRegistry.get(targetType);
            if (targetAgent != null) {
                log.info("意图分发: sessionId={}, targetAgent={}", sessionId, targetType);
                return targetAgent.processStream(question, sessionId, userId);
            }
            log.warn("意图类型 {} 已识别但未注册对应的 Agent, sessionId={}", targetType, sessionId);
        }
        log.info("兜底响应: sessionId={}, intentResult={}", sessionId, intentResult);
        return Flux.just(
                ChatEventVO.builder()
                        .eventType(UserChatEventType.DATA.getValue())
                        .eventData(Objects.requireNonNullElse(intentResult, "抱歉，我暂时无法处理这个请求"))
                        .build(),
                ChatEventVO.builder()
                        .eventType(UserChatEventType.STOP.getValue())
                        .build()
        );
    }

    /**
     * 停止指定会话的所有智能体任务（含多任务模式下未执行的后续子任务）
     */
    public void stop(String sessionId) {
        redisService.deleteObject(MULTI_TASK_STATUS_KEY_PREFIX + sessionId);
        agentRegistry.values().forEach(agent -> {
            try {
                agent.stop(sessionId);
            } catch (Exception e) {
                log.warn("停止 Agent [{}] 时发生异常: sessionId={}, error={}",
                        agent.getAgentType(), sessionId, e.getMessage());
            }
        });
    }

    private Flux<ChatEventVO> multiTaskStream(List<SubTask> subTasks, String sessionId, UUID userId, String question) {
        String multiTaskKey = MULTI_TASK_STATUS_KEY_PREFIX + sessionId;
        int total = subTasks.size();
        boolean summarize = multiTaskSummarizer.isEnabled();
        List<SubTaskResult> taskResults = new CopyOnWriteArrayList<>();
        List<Flux<ChatEventVO>> orderedTasks = new ArrayList<>(total);
        for (int i = 0; i < total; i++) {
            final int index = i;
            SubTask subTask = subTasks.get(i);
            orderedTasks.add(Flux.defer(() -> {
                if (!Boolean.TRUE.equals(redisService.getCacheObject(multiTaskKey))) {
                    log.info("多任务已停止，跳过后续子任务: sessionId={}, index={}/{}",
                            sessionId, index + 1, total);
                    return Flux.empty();
                }
                AgentTypeEnum taskType = AgentTypeEnum.agentNameOf(subTask.getIntent());
                BaseAgent targetAgent = taskType == null ? null : agentRegistry.get(taskType);
                if (targetAgent == null) {
                    log.warn("子任务意图 {} 未注册对应 Agent，跳过: sessionId={}, index={}/{}",
                            subTask.getIntent(), sessionId, index + 1, total);
                    return Flux.empty();
                }
                log.info("开始执行子任务: sessionId={}, index={}/{}, intent={}, subQuery={}",
                        sessionId, index + 1, total, subTask.getIntent(), subTask.getSubQuery());
                TaskProgressVO progress = buildProgress(taskType, subTask, index, total);
                ChatEventVO startEvent = ChatEventVO.builder()
                        .eventType(UserChatEventType.TASK_START.getValue())
                        .eventData(progress)
                        .build();
                Flux<ChatEventVO> taskBody = targetAgent
                        .processStream(subTask.getSubQuery(), sessionId, userId)
                        .filter(event -> event.getEventType() != UserChatEventType.STOP.getValue());
                if (!summarize) {
                    ChatEventVO endEvent = ChatEventVO.builder()
                            .eventType(UserChatEventType.TASK_END.getValue())
                            .eventData(progress)
                            .build();
                    return Flux.concat(Flux.just(startEvent), taskBody, Flux.just(endEvent));
                }
                StringBuilder taskOutput = new StringBuilder();
                List<String> cardHints = new CopyOnWriteArrayList<>();
                return Flux.concat(Flux.just(startEvent),
                        taskBody
                                .doOnNext(event -> collectSubTaskOutput(event, taskOutput, cardHints))
                                .filter(event -> event.getEventType() != UserChatEventType.DATA.getValue()),
                        Flux.defer(() -> {
                            taskResults.add(new SubTaskResult(subTask.getIntent(), subTask.getSubQuery(),
                                    taskOutput.toString(), List.copyOf(cardHints)));
                            return Flux.just(ChatEventVO.builder()
                                    .eventType(UserChatEventType.TASK_END.getValue())
                                    .eventData(progress)
                                    .build());
                        }));
            }));
        }
        Flux<ChatEventVO> pipeline = Flux.concat(orderedTasks)
                .doFirst(() -> redisService.setCacheObject(multiTaskKey, true,
                        MULTI_TASK_STATUS_TIMEOUT_MINUTES, TimeUnit.MINUTES));
        if (summarize) {
            pipeline = pipeline.concatWith(Flux.defer(() ->
                    Boolean.TRUE.equals(redisService.getCacheObject(multiTaskKey))
                            ? multiTaskSummarizer.summarize(question, taskResults, sessionId, multiTaskKey)
                            : Flux.empty()));
        }
        return pipeline
                .concatWith(Flux.defer(() ->
                        Boolean.TRUE.equals(redisService.getCacheObject(multiTaskKey))
                                ? Flux.just(AbstractBaseAgent.STOP_EVENT)
                                : Flux.empty()))
                .doFinally(signalType -> redisService.deleteObject(multiTaskKey));
    }

    /**
     * 构建子任务进度事件载体（statusText 为面向用户的自然语言进度提示）
     */
    private TaskProgressVO buildProgress(AgentTypeEnum taskType, SubTask subTask, int index, int total) {
        return TaskProgressVO.builder()
                .index(index + 1)
                .total(total)
                .intent(subTask.getIntent())
                .subQuery(subTask.getSubQuery())
                .statusText(taskType.getProgressText() + "：" + subTask.getSubQuery())
                .build();
    }

    /**
     * 收集子任务输出素材：文本结果追加到缓冲区，卡片类事件记录提示说明（供汇总智能体引导用户查看）
     */
    private void collectSubTaskOutput(ChatEventVO event, StringBuilder taskOutput, List<String> cardHints) {
        if (event.getEventType() == UserChatEventType.DATA.getValue()
                && event.getEventData() instanceof String text) {
            taskOutput.append(text);
            return;
        }
        if (event.getEventType() == UserChatEventType.CARD.getValue()) {
            cardHints.add("功能跳转卡片");
        } else if (event.getEventType() == UserChatEventType.SYSTEM_DOWNLOAD.getValue()) {
            cardHints.add("文件下载卡片");
        } else if (event.getEventType() == UserChatEventType.SYSTEM_ANALYSIS.getValue()) {
            cardHints.add("日志分析预览卡片");
        }
    }

    /**
     * 获取注册的智能体数量
     */
    public int getRegisteredAgentCount() {
        return agentRegistry.size();
    }

    /**
     * 检查是否已注册指定类型的智能体
     */
    public boolean isAgentRegistered(AgentTypeEnum type) {
        return agentRegistry.containsKey(type);
    }

    /**
     * 兜底响应流
     */
    private Flux<ChatEventVO> fallbackResponse(String message) {
        return Flux.just(
                ChatEventVO.builder()
                        .eventType(UserChatEventType.DATA.getValue())
                        .eventData(message)
                        .build(),
                ChatEventVO.builder()
                        .eventType(UserChatEventType.STOP.getValue())
                        .build()
        );
    }
}
