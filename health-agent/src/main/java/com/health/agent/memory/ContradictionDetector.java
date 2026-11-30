package com.health.agent.memory;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 矛盾检测：新事实与当前投影不一致时，产出一条待确认项。
 *
 * <p>只做规则、不调模型，且在写入前检测。
 */
@Component
public class ContradictionDetector {

    /** 表示"没有"的说法。 */
    private static final List<String> NEGATIONS = List.of("无", "否认", "没有", "阴性", "未见");

    /** 表示"已停药"的说法。 */
    private static final List<String> STOPPED = List.of("停", "已停", "停药", "中断");

    public List<Contradiction> detect(String owner, FactType type, String key, String newValue,
                                      FactLedger ledger) {
        // 1. 取当前投影值；没有旧值就无从比对，直接放行
        var current = ledger.current(owner, type, key);
        if (current.isEmpty()) {
            return List.of();
        }
        // 2. 同一事实的不同说法不算矛盾，免得噪声刷屏
        String oldValue = current.get().value();
        if (equivalent(oldValue, newValue)) {
            return List.of();
        }
        // 3. 真变了才按类型分派规则去定性
        return rules(owner, type, key, oldValue, newValue);
    }

    private List<Contradiction> rules(String owner, FactType type, String key,
                                      String oldValue, String newValue) {
        List<Contradiction> out = new ArrayList<>();

        // 1. 过敏最要命：先分清"有无过敏"翻转（要人确认）和具体过敏原变化
        if (type == FactType.ALLERGY) {
            boolean oldNeg = isNegation(oldValue);
            boolean newNeg = isNegation(newValue);
            if (oldNeg != newNeg) {
                out.add(Contradiction.of(owner, type, key,
                        Contradiction.Kind.ALLERGY_FLIP, Contradiction.Severity.HIGH,
                        oldValue, newValue,
                        oldNeg
                                ? "此前记录为无过敏，本次记录了具体过敏原——可能是新发现，也可能是理解错了"
                                : "此前记录了过敏原，本次记录为无——极可能是模型误判，需确认后才能采信"));
            } else {
                out.add(Contradiction.of(owner, type, key,
                        Contradiction.Kind.VALUE_CHANGED, Contradiction.Severity.MEDIUM,
                        oldValue, newValue, "过敏原记录发生变化"));
            }
            return out;
        }

        // 2. 用药类：停药是有意为之不算矛盾（值仍更新，留给档案页），其余变动按重启或改剂量定性
        if (type == FactType.MEDICATION) {
            if (containsAny(oldValue, STOPPED) && !containsAny(newValue, STOPPED)) {
                out.add(Contradiction.of(owner, type, key,
                        Contradiction.Kind.MEDICATION_RESTART, Contradiction.Severity.MEDIUM,
                        oldValue, newValue, "此前记录为已停药，本次记录为在用——确认是重新开始服用，还是听错了"));
            } else if (containsAny(newValue, STOPPED) && !containsAny(oldValue, STOPPED)) {
                return List.of();
            } else {
                out.add(Contradiction.of(owner, type, key,
                        Contradiction.Kind.DOSAGE_CHANGE, Contradiction.Severity.MEDIUM,
                        oldValue, newValue, "用法或剂量发生变化"));
            }
            return out;
        }

        // 3. 慢病只需提示变化，严重度低
        if (type == FactType.CHRONIC) {
            out.add(Contradiction.of(owner, type, key,
                    Contradiction.Kind.CONDITION_CHANGE, Contradiction.Severity.LOW,
                    oldValue, newValue, "慢病记录发生变化"));
            return out;
        }

        // 4. 其余类型统一按值变化提示
        out.add(Contradiction.of(owner, type, key,
                Contradiction.Kind.VALUE_CHANGED, Contradiction.Severity.LOW,
                oldValue, newValue, "记录值发生变化"));
        return out;
    }

    private static boolean isNegation(String value) {
        return containsAny(value, NEGATIONS);
    }

    private static boolean containsAny(String value, List<String> words) {
        if (value == null) {
            return false;
        }
        return words.stream().anyMatch(value::contains);
    }

    /** 去掉空白和标点，避免同义写法被判成两个值。 */
    static String normalize(String value) {
        if (value == null) {
            return "";
        }
        return value.replaceAll("[\\s，。、；：,.;:（）()\\[\\]【】]", "").trim();
    }

    /**
     * 判断两个值是不是"同一事实的不同说法"。
     *
     * @param a 旧值
     * @param b 新值
     * @return 视为同一事实时返回 true
     */
    static boolean equivalent(String a, String b) {
        // 1. 先归一化再比，避免同义写法被判成两个值
        String ca = canonical(a);
        String cb = canonical(b);
        // 2. 归一化后完全一样就是同一事实，直接采信
        if (ca.equals(cb)) {
            return true;
        }
        // 3. 数字对不上就不是同一事实——剂量差一点都是大事
        if (!numbers(ca).equals(numbers(cb))) {
            return false;
        }
        // 4. 数字一致再比文本相似度，顺序不能反：噪声比漏报更伤信任
        return jaccard(ca, cb) >= 0.6;
    }

    /** 归一化：单位同义、中文数词转阿拉伯、去掉冗余量词。 */
    static String canonical(String value) {
        // 1. 空值当空串，调用方不用判空
        if (value == null) {
            return "";
        }
        // 2. 统一小写，后面匹配才不区分大小写
        String s = value.toLowerCase();
        // 3. 先合并"每日一次"这类同义写法，多出的"一次"会让字符集合对不上
        s = s.replaceAll("(每日|每天|一日|1日)(一次|1次)", "每天");
        s = s.replace("μg", "微克").replace("mcg", "微克").replace("ug", "微克")
                .replace("mg", "毫克").replace("ml", "毫升")
                .replace("每日", "每天").replace("一日", "每天");
        // 4. 中文数词转阿拉伯，再抽掉空白标点
        s = chineseDigits(s);
        return normalize(s);
    }

    /** 只替换"数词 + 量词"里的数词，避免误改病名。 */
    private static String chineseDigits(String s) {
        // 1. 只替换"数词+量词"里的数词，避免把病名里的字也改了
        String[] cn = {"一", "二", "三", "四", "五", "六", "七", "八", "九", "十"};
        for (int i = 0; i < cn.length; i++) {
            s = s.replaceAll(cn[i] + "(?=[年月天次片粒袋周])", String.valueOf(i + 1));
        }
        // 2. 交回替换后的文本
        return s;
    }

    /** 抽出全部数字串；用 List 而非 Set，重复数字也是信息。 */
    private static List<String> numbers(String s) {
        // 1. 扫出所有数字串，剂量、次数这类关键值都在这里
        List<String> out = new ArrayList<>();
        var m = java.util.regex.Pattern.compile("\\d+(\\.\\d+)?").matcher(s);
        while (m.find()) {
            out.add(m.group());
        }
        // 2. 排序后逐位比对，避免顺序不同被误判
        out.sort(String::compareTo);
        return out;
    }

    private static double jaccard(String a, String b) {
        // 1. 切成二元组，用字符组合的相似度代替整串比较
        var sa = bigrams(a);
        var sb = bigrams(b);
        // 2. 任一侧为空就无从比较，相似度记 0
        if (sa.isEmpty() || sb.isEmpty()) {
            return 0;
        }
        // 3. Jaccard 相似度 = 交集大小 / 并集大小
        var inter = new java.util.HashSet<>(sa);
        inter.retainAll(sb);
        var union = new java.util.HashSet<>(sa);
        union.addAll(sb);
        return (double) inter.size() / union.size();
    }

    private static List<String> bigrams(String s) {
        // 1. 每两个相邻字符切一段，作为相似度比较的粒度
        List<String> out = new ArrayList<>();
        for (int i = 0; i + 1 < s.length(); i++) {
            out.add(s.substring(i, i + 2));
        }
        // 2. 返回切好的二元组
        return out;
    }
}
