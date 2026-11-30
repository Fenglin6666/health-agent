package com.health.agent.integration;

import com.health.agent.kernel.infra.Tool;
import com.health.agent.kernel.infra.ToolResult;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * 日常上下文：日期、星期、节气、天气。合成一个工具，减少多次调用往返。
 */
@Component
public class DailyContextTool implements Tool {

    private final AmapClient amap;

    /** 24 节气名称，按公历顺序，每月两个。 */
    private static final String[] TERMS = {
            "小寒", "大寒", "立春", "雨水", "惊蛰", "春分", "清明", "谷雨",
            "立夏", "小满", "芒种", "夏至", "小暑", "大暑", "立秋", "处暑",
            "白露", "秋分", "寒露", "霜降", "立冬", "小雪", "大雪", "冬至"
    };

    /** 21 世纪各节气对应的 C 值（寿星公式）。下标与 TERMS 对齐。 */
    private static final double[] C = {
            5.4055, 20.12, 3.87, 18.73, 5.63, 20.646, 4.81, 20.1,
            5.52, 21.04, 5.678, 21.37, 7.108, 22.83, 7.5, 23.13,
            7.646, 23.042, 8.318, 23.438, 7.438, 22.36, 7.18, 21.94
    };

    private static final String[] WEEKDAY = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    public DailyContextTool(AmapClient amap) {
        this.amap = amap;
    }

    @Override
    public String name() {
        return "daily_context";
    }

    @Override
    public String description() {
        return "查今天的日期、星期、节气和当地天气。回答日常健康提醒（穿衣、作息、过敏、心脑血管注意事项）前先调它，"
                + "不要凭训练数据里的日期和天气作答。";
    }

    @Override
    public String paramsSchema() {
        return """
                {"type":"object",
                 "properties":{
                   "city":{"type":"string","description":"城市名，如「商丘」。会话里已有定位时可以留空"}
                 },
                 "required":[]}
                """;
    }

    @Override
    public String check(Map<String, Object> args) {
        return null;
    }

    @Override
    public ToolResult execute(Map<String, Object> args) {
        // 1. 日期、星期、节气一次算好，模型不该自己推今天是几号
        long t0 = System.currentTimeMillis();
        LocalDate today = LocalDate.now();
        StringBuilder sb = new StringBuilder();

        sb.append("【日期】").append(today.format(DateTimeFormatter.ofPattern("yyyy年M月d日")))
                .append(" ").append(WEEKDAY[today.getDayOfWeek().getValue() - 1]).append('\n');
        sb.append("【节气】").append(solarTerm(today)).append('\n');

        // 2. 天气可能查不到，weather 自己会返回一句说明，直接拼进去
        String weather = weather(args);
        sb.append(weather);

        return ToolResult.ok(name(), sb.toString().trim(), System.currentTimeMillis() - t0);
    }

    /** 当前所处节气：本年度已经过去的最后一个节气。 */
    static String solarTerm(LocalDate date) {
        // 1. 逐个算今年各节气日期，取最后一个不晚于今天的
        int year = date.getYear();
        LocalDate current = null;
        String name = null;
        for (int i = 0; i < TERMS.length; i++) {
            LocalDate d = termDate(year, i);
            if (!d.isAfter(date)) {
                current = d;
                name = TERMS[i];
            }
        }
        // 2. 元旦到小寒之间仍属上一年冬至，单独给说法
        if (name == null) {
            return "冬至（" + TERMS[23] + " 之后，小寒未至）";
        }
        return name + "（" + current.getMonthValue() + "月" + current.getDayOfMonth() + "日起）";
    }

    static LocalDate termDate(int year, int index) {
        // 1. 寿星公式：年份后两位 × 0.2422 加 C 值，再按闰年修正
        int y = year % 100;
        int month = index / 2 + 1;
        int day = (int) Math.floor(y * 0.2422 + C[index]) - (int) Math.floor((y - 1) / 4.0);
        // 2. 夹到 1~31，公式在个别年份会算出界
        day = Math.max(1, Math.min(day, 31));
        return LocalDate.of(year, month, day);
    }

    private String weather(Map<String, Object> args) {
        // 1. 没配地图就没有天气可查
        if (!amap.available()) {
            return "【天气】（未配置地图服务，查不到天气）";
        }
        // 2. 优先用用户给的城市；没有就用会话坐标反查城市名
        String city = args.get("city") == null ? "" : String.valueOf(args.get("city")).trim();
        if (city.isEmpty()) {
            Double lat = toDouble(args.get("_lat"));
            Double lng = toDouble(args.get("_lng"));
            if (lat != null && lng != null) {
                city = amap.cityOf(lat, lng).orElse("");
            }
        }
        // 3. 还是不知道城市就明说要问，不要编天气
        if (city.isEmpty()) {
            return "【天气】（不知道用户在哪个城市。可以直接问一句「你在哪个城市」，不要编天气）";
        }
        // 4. 查未来几天，空结果如实说查不到
        List<AmapClient.Weather> list = amap.weather(city);
        if (list.isEmpty()) {
            return "【天气】（查不到「" + city + "」的天气）";
        }
        // 5. 逐天拼成一行，昼夜天气相同就不写"转"
        StringBuilder sb = new StringBuilder("【天气】").append(city).append('\n');
        for (AmapClient.Weather w : list) {
            sb.append("  ").append(w.date().isBlank() ? "今天" : w.date())
                    .append(" ").append(w.dayWeather());
            if (!w.nightWeather().isBlank() && !w.nightWeather().equals(w.dayWeather())) {
                sb.append("转").append(w.nightWeather());
            }
            sb.append(" ").append(w.dayTemp()).append("~").append(w.nightTemp()).append("℃");
            if (!w.wind().isBlank()) {
                sb.append(" ").append(w.wind());
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    private static Double toDouble(Object v) {
        // 1. 数字直接用，字符串再尝试解析
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        if (v instanceof String s) {
            try {
                return Double.parseDouble(s);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        // 2. 其他类型都当没给坐标
        return null;
    }
}
