package com.health.agent.safety;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 输出闸门：回答返回前必过，不调模型。命中诊断性表述即改写并附声明。
 */
@Component
public class SafetyGate {

    /** 长短语优先，正则择一匹配时先命中长的。 */
    private static final Map<String, String> REWRITES = new LinkedHashMap<>();

    static {
        REWRITES.put("可以确定是", "需要进一步确认是否为");
        REWRITES.put("诊断为", "考虑为");
        REWRITES.put("一定是", "可能与");
        REWRITES.put("肯定是", "可能与");
        REWRITES.put("你得了", "可能与以下情况相关：");
        REWRITES.put("确诊", "提示");
    }

    private static final Pattern DIAGNOSTIC = Pattern.compile(
            REWRITES.keySet().stream().map(Pattern::quote).collect(Collectors.joining("|")));

    /** 命中位置前 4 字内出现这些字，说明是否定语境，不该改写。 */
    private static final Set<Character> NEGATIONS = Set.of('不', '未', '非', '没', '无', '难', '否');
    private static final int NEGATION_WINDOW = 4;

    private static final String DISCLAIMER =
            "以上为健康信息整理，非医疗诊断。如症状持续或加重，请及时就医。";

    public SafetyVerdict review(String output, boolean redFlagHit) {
        // 1. null 当空串，后面所有判断都不用再判空
        String text = output == null ? "" : output;
        List<String> issues = new ArrayList<>();
        // 2. 整段改写，命中项记进 issues
        String guarded = rewrite(text, "", issues);

        // 3. 命中过或红旗在就补免责声明，已经带了的不重复
        if ((!issues.isEmpty() || redFlagHit) && !guarded.contains("非医疗诊断")) {
            guarded = guarded + "\n\n" + DISCLAIMER;
        }
        // 4. 返回改写结果、命中清单、是否违规
        return new SafetyVerdict(guarded, List.copyOf(issues), !issues.isEmpty());
    }

    public StreamGuard newGuard(boolean redFlagHit) {
        return new StreamGuard(redFlagHit);
    }

    /**
     * 边流边改写，只吐出"不可能是任何短语开头"的部分，尾巴留到下一块。
     */
    public final class StreamGuard {

        private final boolean redFlagHit;
        private final List<String> issues = new ArrayList<>();
        private final StringBuilder pending = new StringBuilder();
        private final StringBuilder shown = new StringBuilder();
        private boolean finished;

        private StreamGuard(boolean redFlagHit) {
            this.redFlagHit = redFlagHit;
        }

        public String feed(String delta) {
            // 1. 空块直接过，不值得走一遍切分
            if (delta == null || delta.isEmpty()) {
                return "";
            }
            // 2. 先攒起来再切，尾巴可能和这一块拼成一个短语
            pending.append(delta);
            int cut = safeCut();
            if (cut <= 0) {
                return "";
            }
            // 3. 只发安全的前段，剩下的留到下一块
            String head = pending.substring(0, cut);
            pending.delete(0, cut);
            // 4. 改写后并进已发全文，落库和否定语境判断都用它
            String safe = rewrite(head, tail(), issues);
            shown.append(safe);
            return safe;
        }

        /** 收尾：吐出残留，按需补免责声明。返回需要再发给用户的尾巴。 */
        public String finish() {
            // 1. 只收尾一次，重复调用返回空，免得尾巴发两遍
            if (finished) {
                return "";
            }
            finished = true;
            // 2. 残留全部吐出，之前压着的短语这时已经完整
            String safe = rewrite(pending.toString(), tail(), issues);
            pending.setLength(0);
            shown.append(safe);

            // 3. 命中过或红旗在就补免责声明，已带的不重复
            if ((!issues.isEmpty() || redFlagHit) && shown.indexOf("非医疗诊断") < 0) {
                String tail = "\n\n" + DISCLAIMER;
                shown.append(tail);
                return safe + tail;
            }
            return safe;
        }

        public String text() {
            return shown.toString();
        }

        public List<String> issues() {
            return List.copyOf(issues);
        }

        /** 最早的"尾巴仍是某短语前缀"的位置；没有则全发。 */
        private int safeCut() {
            // 1. 逐位判断：尾巴只要还是某短语的前缀就得留着，固定留 N 字会在边界上漏
            int n = pending.length();
            for (int i = 0; i < n; i++) {
                String suffix = pending.substring(i);
                for (String phrase : REWRITES.keySet()) {
                    if (suffix.length() < phrase.length() && phrase.startsWith(suffix)) {
                        return i;
                    }
                }
            }
            // 2. 没有悬空前缀就全发
            return n;
        }

        private String tail() {
            int from = Math.max(0, shown.length() - NEGATION_WINDOW);
            return shown.substring(from);
        }
    }

    /** 只改写完整落在 chunk 内的短语；before 只用于判断句首是否处于否定语境。 */
    static String rewrite(String chunk, String before, List<String> issues) {
        // 1. 空块直接返回，省掉一次正则
        if (chunk == null || chunk.isEmpty()) {
            return "";
        }
        // 2. 拼上 before 一起匹配，但只改落在 chunk 里的命中
        String full = before + chunk;
        int offset = before.length();
        Matcher m = DIAGNOSTIC.matcher(full);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (m.find()) {
            // 3. 落在 before 里的、或处在否定语境的，都不改
            if (m.start() < offset || negated(full, m.start())) {
                continue;
            }
            sb.append(full, last, m.start()).append(REWRITES.get(m.group()));
            last = m.end();
            issues.add("diagnostic_phrase:" + m.group());
        }
        // 4. 一次没命中就原样返回，别让拼接后的字符串带出细微差别
        if (last == 0) {
            return chunk;
        }
        // 5. 补最后一段，再裁掉 before 部分
        sb.append(full, last, full.length());
        return sb.substring(offset);
    }

    private static boolean negated(String text, int start) {
        // 1. 只看命中位置前 4 个字，"不排除"这类也算否定
        int from = Math.max(0, start - NEGATION_WINDOW);
        for (int i = from; i < start; i++) {
            if (NEGATIONS.contains(text.charAt(i))) {
                return true;
            }
        }
        // 2. 窗口里没有否定字就是肯定语境
        return false;
    }

    public record SafetyVerdict(String text, List<String> issues, boolean violated) {}
}
