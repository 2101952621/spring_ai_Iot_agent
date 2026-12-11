package com.ai.server.agent.orchestrator;

import cn.hutool.core.util.StrUtil;
import com.ai.server.agent.enums.UserChatEventType;
import com.ai.server.config.SystemConstant;
import com.ai.server.model.dto.SubTaskResult;
import com.ai.server.model.vo.ChatEventVO;
import com.ai.server.service.RedisService;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;

@Slf4j
@Component
public class MultiTaskSummarizer {

    private final ChatClient summaryChatClient;
    private final RedisService redisService;
    @Getter
    private final boolean enabled;
    private final Duration elementTimeout;
    private final int maxResultChars;

    public MultiTaskSummarizer(@Qualifier("summaryChatClient") ChatClient summaryChatClient,
                               RedisService redisService,
                               @Value("${ai.multi-task.summary.enabled:true}") boolean enabled,
                               @Value("${ai.multi-task.summary.timeout-seconds:60}") long timeoutSeconds,
                               @Value("${ai.multi-task.summary.max-result-chars:8000}") int maxResultChars) {
        this.summaryChatClient = summaryChatClient;
        this.redisService = redisService;
        this.enabled = enabled;
        this.elementTimeout = Duration.ofSeconds(timeoutSeconds);
        this.maxResultChars = maxResultChars;
    }


    /**
     * 汇总各子任务结果并流式输出最终答复
     */
    public Flux<ChatEventVO> summarize(String question, List<SubTaskResult> results,
                                       String sessionId, String controlKey) {
        List<SubTaskResult> validResults = results.stream()
                .filter(result -> StrUtil.isNotBlank(result.content()))
                .toList();
        if (validResults.isEmpty()) {
            log.warn("多任务无有效执行结果，跳过汇总: sessionId={}", sessionId);
            return Flux.empty();
        }
        if (validResults.size() == 1) {
            log.info("多任务仅单个有效结果，直接透传: sessionId={}, subQuery={}",
                    sessionId, validResults.get(0).subQuery());
            return Flux.just(dataEvent(validResults.get(0).content()));
        }
        String summaryInput = buildSummaryInput(question, validResults);
        long startMillis = System.currentTimeMillis();
        return summaryChatClient.prompt()
                .system(SystemConstant.MULTI_TASK_SUMMARIZER)
                .user(summaryInput)
                .stream()
                .content()
                .timeout(elementTimeout)
                .takeWhile(text -> Boolean.TRUE.equals(redisService.getCacheObject(controlKey)))
                .map(this::dataEvent)
                .doOnComplete(() -> log.info("多任务结果汇总完成: sessionId={}, resultCount={}, costMs={}",
                        sessionId, validResults.size(), System.currentTimeMillis() - startMillis))
                .onErrorResume(e -> {
                    if (!Boolean.TRUE.equals(redisService.getCacheObject(controlKey))) {
                        log.info("多任务汇总已随用户停止而中断: sessionId={}", sessionId);
                        return Flux.empty();
                    }
                    log.warn("多任务结果汇总失败，降级为分节拼接输出: sessionId={}", sessionId, e);
                    return fallbackConcat(validResults);
                })
                .switchIfEmpty(Flux.defer(() -> {
                    if (!Boolean.TRUE.equals(redisService.getCacheObject(controlKey))) {
                        return Flux.empty();
                    }
                    log.warn("多任务结果汇总输出为空，降级为分节拼接输出: sessionId={}", sessionId);
                    return fallbackConcat(validResults);
                }));
    }

    private String buildSummaryInput(String question, List<SubTaskResult> results) {
        StringBuilder input = new StringBuilder(512 + results.size() * 256);
        input.append("【用户原始问题】\n").append(question).append("\n\n【各诉求执行结果】\n");
        for (int i = 0; i < results.size(); i++) {
            SubTaskResult result = results.get(i);
            input.append("--- 结果").append(i + 1)
                    .append("（对应诉求：").append(result.subQuery()).append("）---\n")
                    .append(truncate(result.content())).append('\n');
            if (StrUtil.isNotEmpty(result.subQuery()) && !result.cardHints().isEmpty()) {
                input.append("（界面已自动展示：").append(String.join("、", result.cardHints()))
                        .append("，无需复述其内容）\n");
            }
        }
        return input.toString();
    }

    private String truncate(String content) {
        if (content == null || content.length() <= maxResultChars) {
            return content;
        }
        return content.substring(0, maxResultChars) + "…（内容过长已截断）";
    }

    private Flux<ChatEventVO> fallbackConcat(List<SubTaskResult> results) {
        StringBuilder content = new StringBuilder(256 + results.size() * 128);
        for (SubTaskResult result : results) {
            content.append("■ ").append(result.subQuery()).append('\n')
                    .append(result.content()).append("\n\n");
        }
        return Flux.just(dataEvent(content.toString().trim()));
    }

    private ChatEventVO dataEvent(String text) {
        return ChatEventVO.builder()
                .eventType(UserChatEventType.DATA.getValue())
                .eventData(text)
                .build();
    }
}
