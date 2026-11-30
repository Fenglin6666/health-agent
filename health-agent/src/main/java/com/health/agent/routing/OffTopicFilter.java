package com.health.agent.routing;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 前置过滤：只拦"明确不是健康问题"的输入，不做业务路由。
 *
 * <p>判断"这是问药还是问诊"必须交给 LLM——用关键词判业务意图，一旦判错整条链路都错，
 * 而且错得理直气壮。"我爸突然说话不清、右手抬不起来"命中"怎么回事"就会被答一段养生建议。
 *
 * <p>这里只回答"这句话要不要送进模型"：纯寒暄，或明确的域外请求且不含任何健康信号词。
 * 漏拦的代价是多一次模型调用，误拦的代价是用户被拒绝回答——两者不对等，所以一律偏向放行。
 */
@Component
public class OffTopicFilter {

    private static final Logger log = LoggerFactory.getLogger(OffTopicFilter.class);

    /** 命中即拦截的结果。reply 是直接返回给用户的文本，不经过模型。 */
    public record Block(String kind, String reply) {}

    private final Set<String> greetings = new HashSet<>();
    private final List<String> offTopicPhrases = new ArrayList<>();
    private final List<String> healthWords = new ArrayList<>();

    public OffTopicFilter() {
        try (InputStream in = new ClassPathResource("configs/rules/off_topic.yaml").getInputStream()) {
            // 1. 读词表：寒暄、域外信号、健康信号三类分开装
            Map<String, Object> root = new Yaml().load(in);
            if (root != null) {
                loadGreetings(root.get("greetings"));
                loadOffTopic(root.get("off_topic"));
                loadList(root.get("health"), healthWords);
            }
            // 2. 启动时打出各类条数，方便确认词表真的加载进来了
            log.info("域外过滤加载：寒暄 {} 条，域外信号 {} 条，健康信号 {} 条",
                    greetings.size(), offTopicPhrases.size(), healthWords.size());
        } catch (Exception e) {
            // 3. 词表读不到就起不来：空词表等于关闭过滤，而静默失效没人会发现
            throw new IllegalStateException("failed to load configs/rules/off_topic.yaml", e);
        }
    }

    public Optional<Block> check(String input) {
        // 1. 先归一化：去掉空白标点、转小写，再匹配词表
        String text = normalize(input);
        if (text.isEmpty()) {
            return Optional.empty();
        }
        // 2. 纯寒暄直接回预设话术，不进模型
        if (greetings.contains(text)) {
            return Optional.of(new Block("greeting", GREETING_REPLY));
        }

        // 3. 没命中域外信号就放行
        String hit = firstHit(text, offTopicPhrases);
        if (hit == null) {
            return Optional.empty();
        }
        // 4. 域外与健康信号双命中一律放行：宁可多调一次模型，也不误挡可能沾健康的问题
        if (firstHit(text, healthWords) != null) {
            log.debug("域外信号 '{}' 与健康信号同现，放行给 Manager", hit);
            return Optional.empty();
        }
        // 5. 只剩域外信号，明确拦截
        log.debug("域外拦截：命中 '{}'", hit);
        return Optional.of(new Block("off_topic", OFF_TOPIC_REPLY));
    }

    private static final String GREETING_REPLY =
            "你好，我是健康管家。可以描述症状、问药品用法、让我解读检查报告，或者帮你找附近的药店和医院。";

    private static final String OFF_TOPIC_REPLY =
            "我是健康助手，只处理症状、用药、检查报告和就医相关的问题，这个我帮不上忙。"
                    + "如果有身体不舒服的地方，可以直接说。";

    private static String firstHit(String text, List<String> phrases) {
        // 1. 顺序找第一个命中的词，命中的词要回传，日志里能看出是被什么挡的
        for (String p : phrases) {
            if (text.contains(p)) {
                return p;
            }
        }
        // 2. 一个都没命中返回 null，调用方据此放行
        return null;
    }

    @SuppressWarnings("unchecked")
    private void loadGreetings(Object node) {
        // 1. 节点必须是列表，类型不对直接跳过
        if (node instanceof List<?> list) {
            // 2. 每个词归一化后收进集合，匹配时才和输入同一口径
            for (Object item : list) {
                greetings.add(normalize(String.valueOf(item)));
            }
        }
    }

    /** 域外信号按类别分组，这里只关心"有哪些词"，分类是给人看的。 */
    private void loadOffTopic(Object node) {
        // 1. 节点是 map 才处理，每类信号是一组词
        if (node instanceof Map<?, ?> map) {
            // 2. 不关心分类，把各组词都摊平进同一个列表
            for (Object value : ((Map<String, Object>) map).values()) {
                loadList(value, offTopicPhrases);
            }
        }
    }

    private static void loadList(Object node, List<String> target) {
        // 1. 节点是列表才遍历，类型不对跳过
        if (node instanceof List<?> list) {
            for (Object item : list) {
                // 2. 归一化后非空才收，空串会误命中所有输入
                String s = normalize(String.valueOf(item));
                if (!s.isEmpty()) {
                    target.add(s);
                }
            }
        }
    }

    static String normalize(String s) {
        return s == null ? "" : s.toLowerCase()
                .replaceAll("[\\s，。？！、,.?!~…—\\-]+", "")
                .trim();
    }
}
