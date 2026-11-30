package com.health.agent.knowledge;

import com.health.agent.kernel.infra.Tool;
import com.health.agent.kernel.infra.ToolResult;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 检验指标参考查询。
 *
 * <p>报告解读最常被问"这个箭头什么意思"，回答它需要三样模型记不准的东西：参考范围、
 * 偏高偏低各意味着什么、下一步查什么。让模型凭记忆说范围，它会给一个人均适用的"正常值"。
 * 数据在 {@code configs/knowledge/lab_reference.yaml}，改指标不用改代码。
 */
@Component
public class LabReferenceTool implements Tool {

    private final List<Map<String, String>> items = new ArrayList<>();

    @SuppressWarnings("unchecked")
    public LabReferenceTool() {
        // 1. 参考表随应用启动加载，改指标只改 yaml 不用动代码
        try (InputStream in = new ClassPathResource("configs/knowledge/lab_reference.yaml").getInputStream()) {
            Map<String, Object> root = new Yaml().load(in);
            Object list = root == null ? null : root.get("items");
            if (list instanceof List<?> l) {
                // 2. 每个条目统一转成字符串 map，后面查表不用再判类型
                for (Object o : l) {
                    Map<String, String> m = new LinkedHashMap<>();
                    ((Map<String, Object>) o).forEach((k, v) -> m.put(k, v == null ? "" : String.valueOf(v)));
                    items.add(m);
                }
            }
        } catch (Exception e) {
            // 3. 读不到就起不来：带着空表跑会一直回"没有这个指标"，没人会发现是配置丢了
            throw new IllegalStateException("failed to load configs/knowledge/lab_reference.yaml", e);
        }
    }

    @Override
    public String name() {
        return "lab_reference";
    }

    @Override
    public String description() {
        return "查检验指标的参考范围、偏高/偏低通常提示什么、以及下一步该查什么。"
                + "用户贴出化验单或问「这个箭头什么意思」时先调它，不要凭记忆报参考范围。"
                + "一次可以查多个指标，用逗号分隔。";
    }

    @Override
    public String paramsSchema() {
        return """
                {"type":"object",
                 "properties":{
                   "items":{"type":"string","description":"指标名，多个用逗号分隔，如「血红蛋白,血小板」"}
                 },
                 "required":["items"]}
                """;
    }

    @Override
    public String check(Map<String, Object> args) {
        Object v = args.get("items");
        return v == null || String.valueOf(v).isBlank() ? "items 不能为空" : null;
    }

    @Override
    public ToolResult execute(Map<String, Object> args) {
        // 1. 把用户输入按中英文逗号、顿号、空白拆成指标名
        long t0 = System.currentTimeMillis();
        StringBuilder sb = new StringBuilder();
        int found = 0;
        List<String> missed = new ArrayList<>();
        for (String raw : String.valueOf(args.get("items")).split("[,，、;；\\s]+")) {
            String name = raw.trim();
            if (name.isEmpty()) {
                continue;
            }
            // 2. 查到的渲染出来，查不到的攒着最后一起交代
            Map<String, String> hit = lookup(name);
            if (hit == null) {
                missed.add(name);
                continue;
            }
            found++;
            appendHit(sb, hit);
        }
        // 3. 补上缺哪些指标和范围免责，模型据此决定能不能按常识解释
        appendTail(sb, missed, found);
        return ToolResult.ok(name(), sb.toString().trim(), System.currentTimeMillis() - t0);
    }

    private static void appendHit(StringBuilder sb, Map<String, String> hit) {
        // 1. 名称和单位先起头，单位缺省就不占位
        sb.append("【").append(hit.get("name")).append("】");
        if (!hit.get("unit").isBlank()) {
            sb.append("单位 ").append(hit.get("unit"));
        }
        sb.append('\n');
        // 2. 参考范围、偏高、偏低、下一步四行固定输出，模型照着抄不会漏
        sb.append("  参考范围：").append(hit.get("range")).append('\n');
        sb.append("  偏高：").append(hit.get("high")).append('\n');
        sb.append("  偏低：").append(hit.get("low")).append('\n');
        sb.append("  下一步：").append(hit.get("next")).append('\n');
    }

    private static void appendTail(StringBuilder sb, List<String> missed, int found) {
        // 1. 缺的指标要列出来，模型才知道哪些不能编参考范围
        if (!missed.isEmpty()) {
            sb.append("（参考表里没有：").append(String.join("、", missed))
                    .append("。这些可以按医学常识解释，但不要编参考范围）\n");
        }
        // 2. 有命中才加免责：范围随仪器变，必须以报告单为准
        if (found > 0) {
            sb.append("（参考范围随仪器和检测方法不同，请以报告单上印的范围为准）");
        }
    }

    /** 先精确匹配名称，再匹配别名，最后做包含匹配——用户很少写全称。 */
    private Map<String, String> lookup(String query) {
        // 1. 先精确匹配名称，用户写全称时一步到位
        for (Map<String, String> it : items) {
            if (it.get("name").equals(query)) {
                return it;
            }
        }
        // 2. 再匹配别名，简称、英文缩写走这里
        for (Map<String, String> it : items) {
            if (it.get("aliases").contains(query)) {
                return it;
            }
        }
        // 3. 最后做包含匹配兜底，容忍"血红蛋白偏低"这种带修饰的说法
        for (Map<String, String> it : items) {
            if (it.get("name").contains(query) || query.contains(it.get("name"))) {
                return it;
            }
            for (String alias : it.get("aliases").split("[,\\[\\]\\s]+")) {
                if (!alias.isBlank() && (alias.equalsIgnoreCase(query) || query.toUpperCase().contains(alias.toUpperCase()))) {
                    return it;
                }
            }
        }
        return null;
    }
}
