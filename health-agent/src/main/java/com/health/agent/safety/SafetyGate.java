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
 * 输出闸门：回答返回前必过，不调模型。
 *
 * <p>命中诊断性表述就改写并附声明——不再区分 self / public 模式。
 * 旧 ADR-13 让 self 模式只记录不改写，结果是"你得了 X"原样给到用户，硬约束形同虚设。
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
        String text = output == null ? "" : output;
        List<String> issues = new ArrayList<>();
        String guarded = rewrite(text, "", issues);

        if ((!issues.isEmpty() || redFlagHit) && !guarded.contains("非医疗诊断")) {
            guarded = guarded + "\n\n" + DISCLAIMER;
        }
        return new SafetyVerdict(guarded, List.copyOf(issues), !issues.isEmpty());
    }

    public StreamGuard newGuard(boolean redFlagHit) {
        return new StreamGuard(redFlagHit);
    }

    /**
     * 边流边改写。只吐出"不可能是任何短语开头"的部分，尾巴留着等下一块。
     *
     * <p>固定留 N 个字不够——短语可能正好切在边界上，前半截漏出去就补不回来了。
     * 这里改成按前缀判断：尾巴只要还是某个短语的前缀，就一个字都不发。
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
            if (delta == null || delta.isEmpty()) {
                return "";
            }
            pending.append(delta);
            int cut = safeCut();
            if (cut <= 0) {
                return "";
            }
            String head = pending.substring(0, cut);
            pending.delete(0, cut);
            String safe = rewrite(head, tail(), issues);
            shown.append(safe);
            return safe;
        }

        /** 收尾：吐出残留，按需补免责声明。返回需要再发给用户的尾巴。 */
        public String finish() {
            if (finished) {
                return "";
            }
            finished = true;
            String safe = rewrite(pending.toString(), tail(), issues);
            pending.setLength(0);
            shown.append(safe);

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
            int n = pending.length();
            for (int i = 0; i < n; i++) {
                String suffix = pending.substring(i);
                for (String phrase : REWRITES.keySet()) {
                    if (suffix.length() < phrase.length() && phrase.startsWith(suffix)) {
                        return i;
                    }
                }
            }
            return n;
        }

        private String tail() {
            int from = Math.max(0, shown.length() - NEGATION_WINDOW);
            return shown.substring(from);
        }
    }

    /** 只改写完整落在 chunk 内的短语；before 只用于判断句首是否处于否定语境。 */
    static String rewrite(String chunk, String before, List<String> issues) {
        if (chunk == null || chunk.isEmpty()) {
            return "";
        }
        String full = before + chunk;
        int offset = before.length();
        Matcher m = DIAGNOSTIC.matcher(full);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (m.find()) {
            if (m.start() < offset || negated(full, m.start())) {
                continue;
            }
            sb.append(full, last, m.start()).append(REWRITES.get(m.group()));
            last = m.end();
            issues.add("diagnostic_phrase:" + m.group());
        }
        if (last == 0) {
            return chunk;
        }
        sb.append(full, last, full.length());
        return sb.substring(offset);
    }

    private static boolean negated(String text, int start) {
        int from = Math.max(0, start - NEGATION_WINDOW);
        for (int i = from; i < start; i++) {
            if (NEGATIONS.contains(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    public record SafetyVerdict(String text, List<String> issues, boolean violated) {}
}
