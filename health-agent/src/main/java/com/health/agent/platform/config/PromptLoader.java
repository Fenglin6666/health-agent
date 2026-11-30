package com.health.agent.platform.config;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Prompt 加载器：从 classpath 读取 prompt，支持 {{include:片段名}} 复用片段。
 */
@Component
public class PromptLoader {

    private static final Pattern INCLUDE = Pattern.compile("\\{\\{include:([a-zA-Z0-9_-]+)}}");
    private static final int MAX_DEPTH = 3;

    private final Map<String, String> cache = new ConcurrentHashMap<>();

    public String load(String classpathLocation) {
        return cache.computeIfAbsent(classpathLocation, path -> expand(read(path), 0));
    }

    private String expand(String text, int depth) {
        // 1. 先卡嵌套深度，超了说明存在循环引用，直接失败而不是无限递归
        if (depth > MAX_DEPTH) {
            throw new IllegalStateException("prompt 片段嵌套超过 " + MAX_DEPTH + " 层，可能存在循环引用");
        }
        // 2. 逐个匹配 include 标记，把片段递归展开后替换进去
        Matcher m = INCLUDE.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String fragment = read("prompts/fragments/" + m.group(1) + ".md");
            m.appendReplacement(sb, Matcher.quoteReplacement(expand(fragment, depth + 1)));
        }
        // 3. 拼上最后一个标记之后的尾巴，得到完整文本
        m.appendTail(sb);
        return sb.toString();
    }

    private String read(String path) {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            // 1. 按 UTF-8 读全量，prompt 里有中文，编码必须固定
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            // 2. 读不到就带路径抛出，否则要等启动后才发现 prompt 缺了
            throw new IllegalStateException("prompt not found: " + path, e);
        }
    }

    /** 简单占位符替换。模板变量统一用 {{name}} 形式。 */
    public static String fill(String template, Map<String, String> vars) {
        // 1. 逐个占位符替换，null 值当空串，避免把 "null" 拼进 prompt
        String out = template;
        for (var entry : vars.entrySet()) {
            out = out.replace("{{" + entry.getKey() + "}}",
                    entry.getValue() == null ? "" : entry.getValue());
        }
        // 2. 替换结果就是最终 prompt，直接交给调用方
        return out;
    }
}
