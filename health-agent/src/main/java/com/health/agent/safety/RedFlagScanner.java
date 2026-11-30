package com.health.agent.safety;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 红旗扫描器：每轮输入全量扫，不依赖科室分类，成本 &lt; 1ms。
 */
@Component
public class RedFlagScanner {

    private static final Logger log = LoggerFactory.getLogger(RedFlagScanner.class);

    private final List<RedFlag> flags = new ArrayList<>();

    @SuppressWarnings("unchecked")
    public RedFlagScanner(ObjectMapper mapper) {
        try (InputStream in = new ClassPathResource("configs/safety/red_flags.yaml").getInputStream()) {
            // 1. 读规则文件，取出 red_flags 列表
            Map<String, Object> root = new Yaml().load(in);
            Object node = root == null ? null : root.get("red_flags");
            if (node instanceof List<?> items) {
                // 2. 逐条转成 RedFlag，缺 id 或没有任何匹配条件的规则跳过，否则永远不命中
                for (Object item : items) {
                    RedFlag flag = mapper.convertValue(item, RedFlag.class);
                    if (flag.id() != null && (!flag.anyOf().isEmpty() || !flag.anyPattern().isEmpty())) {
                        flags.add(flag);
                    }
                }
            }
            // 3. 启动时打出条数，确认规则真的加载了
            log.info("red flags loaded: {}", flags.size());
        } catch (Exception e) {
            // 4. 读不到就起不来，没有安全网比误报更危险
            throw new IllegalStateException("failed to load red flags", e);
        }
    }

    public Optional<RedFlag> scan(String input, Integer age) {
        // 1. 不依赖科室分类：分片越准漏检越安静（上腹痛可能是下壁心梗），这是最后的安全网
        for (RedFlag flag : flags) {
            // 2. 命中即返回第一条并告警，宁可误报也别漏
            if (flag.matches(input, age)) {
                log.warn("red flag hit: {}", flag.id());
                return Optional.of(flag);
            }
        }
        // 3. 全部没命中才算安全
        return Optional.empty();
    }

    public int size() {
        return flags.size();
    }
}
