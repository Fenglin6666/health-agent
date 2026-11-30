package com.health.agent.memory;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 构造每次会话预加载的"患者画像"（injected context）。
 *
 * <p>档案段 ≤ 400 字，习惯段 ≤ 120 字；安全信息不能被体验信息挤占。
 */
@Component
public class DigestBuilder {

    private static final int MAX_CHARS = 400;
    private static final int MAX_HABIT_CHARS = 120;
    private static final int MAX_CONTRADICTIONS = 3;

    private final FactLedger ledger;
    private final ContradictionStore contradictions;
    private final HabitStore habits;

    public DigestBuilder(FactLedger ledger, ContradictionStore contradictions, HabitStore habits) {
        // 1. 三个依赖都是读路径，画像只读不写
        this.ledger = ledger;
        this.contradictions = contradictions;
        this.habits = habits;
    }

    public String build(String owner) {
        // 1. 档案段和习惯段各自封顶，拼起来才是整段注入上下文
        String profile = buildProfile(owner);
        String habit = buildHabit(owner);
        // 2. 谁空就省掉谁，避免留下空标题白占字数
        if (profile.isEmpty()) {
            return habit;
        }
        return habit.isEmpty() ? profile : profile + "\n" + habit;
    }

    /** 档案段：健康事实。没有事实也没有待确认项时返回空串。 */
    public String buildProfile(String owner) {
        // 1. 事实和待确认项一起取，两者都空就没画像可给
        Map<FactType, List<FactLedger.Value>> snapshot = ledger.snapshot(owner);
        List<Contradiction> open = contradictions.open(owner);
        if (snapshot.isEmpty() && open.isEmpty()) {
            return "";
        }

        // 2. 待确认项排最前：安全信息不能被体验信息挤占
        StringBuilder sb = new StringBuilder("【患者画像】\n");
        appendContradictions(sb, open);
        // 3. 按固定顺序铺各类事实，过敏和用药靠前
        append(sb, "过敏", snapshot.get(FactType.ALLERGY));
        append(sb, "长期用药", snapshot.get(FactType.MEDICATION));
        append(sb, "慢病", snapshot.get(FactType.CHRONIC));
        append(sb, "状态", snapshot.get(FactType.PREGNANCY));
        append(sb, "手术", snapshot.get(FactType.SURGERY));

        // 4. 整段封顶，超长截断——注入上下文不能无限吃 token
        String text = sb.toString().trim();
        return text.length() <= MAX_CHARS ? text : text.substring(0, MAX_CHARS) + "…";
    }

    /** 习惯段：偏好，单独封顶；输出成一行式，让模型当语气参考而非清单。 */
    public String buildHabit(String owner) {
        // 1. 没习惯就不占位，返回空让上层省略这一段
        Map<HabitStore.HabitKey, String> snapshot = habits.snapshot(owner);
        if (snapshot.isEmpty()) {
            return "";
        }
        // 2. 按白名单顺序拼成一行，跳过的键不留空标签
        StringBuilder sb = new StringBuilder("【习惯】");
        boolean first = true;
        for (HabitStore.HabitKey k : HabitStore.HabitKey.values()) {
            String v = snapshot.get(k);
            if (v == null || v.isBlank()) {
                continue;
            }
            if (!first) {
                sb.append("；");
            }
            sb.append(k.label()).append("：").append(v);
            first = false;
        }
        // 3. 一个都没拼上就还是空；习惯段单独封顶
        if (first) {
            return "";
        }
        String text = sb.toString();
        return text.length() <= MAX_HABIT_CHARS ? text : text.substring(0, MAX_HABIT_CHARS) + "…";
    }

    /** 待确认项要写成"问题"而不是"结论"，模型才会主动向用户核实。 */
    private static void appendContradictions(StringBuilder sb, List<Contradiction> open) {
        // 1. 没有待确认项就什么都不加
        if (open.isEmpty()) {
            return;
        }
        // 2. 写成"此前…本次…"的问题句式，最多列三条免得喧宾夺主
        sb.append("待确认（不要当成事实，必要时向用户核实）：");
        int n = 0;
        for (Contradiction c : open) {
            if (n++ > 0) {
                sb.append("；");
            }
            sb.append(c.key()).append(" 此前为「").append(c.oldValue())
                    .append("」，本次为「").append(c.newValue()).append("」");
            if (n >= MAX_CONTRADICTIONS) {
                break;
            }
        }
        // 3. 收尾换行，和后面的事实段隔开
        sb.append('\n');
    }

    private static void append(StringBuilder sb, String label, List<FactLedger.Value> values) {
        // 1. 这一类没值就整行省略，不留空标签
        if (values == null || values.isEmpty()) {
            return;
        }
        // 2. 值有额外说明才加括号，和 key 相同的只显示一次
        sb.append(label).append("：");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                sb.append("、");
            }
            sb.append(values.get(i).key());
            if (!values.get(i).value().equals(values.get(i).key())) {
                sb.append("（").append(values.get(i).value()).append("）");
            }
        }
        // 3. 每类占一行，方便模型按行读
        sb.append('\n');
    }
}
