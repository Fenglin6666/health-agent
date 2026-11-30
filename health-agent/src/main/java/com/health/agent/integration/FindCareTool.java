package com.health.agent.integration;

import com.health.agent.kernel.infra.Tool;
import com.health.agent.kernel.infra.ToolResult;
import com.health.agent.knowledge.DepartmentIndex;
import com.health.agent.knowledge.ReferralIndex;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 就医路径：挂什么科 + 附近去哪。
 *
 * <p>两件事放一个工具里，因为实际对话中它们是一次动作——用户问"我该去哪看"，不会先问科室再问医院。
 * 科室建议来自参考表，输出里标注"通常"，模型判断是急症时可以直接推翻。
 */
@Component
public class FindCareTool implements Tool {

    private final AmapClient amap;
    private final DepartmentIndex departments;
    private final ReferralIndex referrals;

    public FindCareTool(AmapClient amap, DepartmentIndex departments, ReferralIndex referrals) {
        // 1. 三个依赖启动时注入，工具本身无状态
        this.amap = amap;
        this.departments = departments;
        this.referrals = referrals;
    }

    @Override
    public String name() {
        return "find_care";
    }

    @Override
    public String description() {
        return "查就医路径：根据症状建议挂什么科，并检索附近的医院或药店（名称、地址、距离、营业时间、电话）。"
                + "只返回「有哪些地方」，没有挂号、号源、库存信息。"
                + "用户问「挂什么科」「去哪看」「附近有没有药店」时用这个。";
    }

    @Override
    public String paramsSchema() {
        return """
                {"type":"object",
                 "properties":{
                   "symptom":{"type":"string","description":"用户的症状或病名，用来建议科室；只找药店时可以不填"},
                   "kind":{"type":"string","enum":["hospital","pharmacy"],"description":"找医院还是药店，默认 hospital"},
                   "address":{"type":"string","description":"用户给的文字地址，如「商丘市睢阳区神火大道南段」。会话里已有定位时不用填"},
                   "severity":{"type":"string","enum":["mild","severe"],"description":"重症（肿瘤、心脑血管事件、需要手术的）传 severe，会额外给强势科室参考"},
                   "keywords":{"type":"string","description":"可选，如「24小时」「急诊」「三甲」"}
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
        // 1. 先把科室和强势医院写进输出，地图查不到也不影响这两项
        long t0 = System.currentTimeMillis();
        StringBuilder sb = new StringBuilder();
        String symptom = str(args, "symptom");

        appendDepartment(sb, symptom);
        appendReferral(sb, symptom, str(args, "severity"));

        // 2. 没配地图就到此为止，明确告诉模型查不到附近地点
        if (!amap.available()) {
            sb.append("（地图服务未配置，查不到附近地点）");
            return ok(sb, t0);
        }

        // 3. 定类型并定位，定位失败时 locate 已写好提示，直接收尾
        String kind = String.valueOf(args.getOrDefault("kind", "hospital"));
        AmapClient.Point loc = locate(args, sb);
        if (loc == null) {
            return ok(sb, t0);
        }

        // 4. 药店和医院半径不同，按类型选半径和 POI 码
        int radius = radiusOf(kind);
        String type = "pharmacy".equals(kind) ? AmapClient.TYPE_PHARMACY : AmapClient.TYPE_HOSPITAL;
        List<AmapClient.Poi> pois = amap.around(loc, str(args, "keywords"), type, radius);
        if (pois.isEmpty()) {
            appendNoResult(sb, radius);
            return ok(sb, t0);
        }
        // 5. 有结果就渲染成清单，只有位置和营业信息
        appendPois(sb, pois, kind);
        return ok(sb, t0);
    }

    private void appendDepartment(StringBuilder sb, String symptom) {
        departments.suggest(symptom).ifPresent(dept ->
                sb.append("【建议科室】").append(dept)
                        .append("（这是常见症状的通用对应关系，最终以医院分诊为准）\n"));
    }

    /** 重症先给强势科室参考：离得近不等于看得好，这条必须在距离之前说。 */
    private void appendReferral(StringBuilder sb, String symptom, String severity) {
        // 1. 非重症不查强势科室，普通病种按距离选就行
        if (!"severe".equals(severity)) {
            return;
        }
        // 2. 重症先给强势科室参考，必须排在距离之前——近不等于看得好
        referrals.match(symptom).ifPresent(r ->
                sb.append("【强势科室参考】").append(r.condition()).append(" 方向公认较强的是：")
                        .append(String.join("、", r.hospitals()))
                        .append("\n（按公开常识整理，非官方排名；实际以医院官方和挂号平台为准）\n"));
    }

    /** 坐标优先：用户设过定位就不再问地址。返回 null 表示 sb 里已经写好了给用户看的话。 */
    private AmapClient.Point locate(Map<String, Object> args, StringBuilder sb) {
        // 1. 定位优先：用户设过坐标就不必再问地址
        Double lat = toDouble(args.get("_lat"));
        Double lng = toDouble(args.get("_lng"));
        String address = str(args, "address").trim();
        // 2. 没坐标但有地址就地理编码，失败时把追问话术写进 sb 并返回 null
        if ((lat == null || lng == null) && !address.isBlank()) {
            var geo = amap.geocode(address);
            if (geo.isEmpty()) {
                sb.append("（没能识别这个地址：").append(address)
                        .append("，可以让用户说得更具体一些，比如加上城市和区）\n");
                return null;
            }
            lat = geo.get().lat();
            lng = geo.get().lng();
            sb.append("【定位】按「").append(geo.get().formattedAddress()).append("」查\n");
        }
        // 3. 仍然没有坐标就提示问城市，别硬编一个位置
        if (lat == null || lng == null) {
            sb.append("（没有位置信息。可以问用户所在的城市或区域，例如「朝阳区望京」）");
            return null;
        }
        return new AmapClient.Point(lat, lng);
    }

    /** 半径按类型分开：药店到处都有 3 公里够；医院在地级市很稀疏，3 公里可能一家都查不到。 */
    private static int radiusOf(String kind) {
        return "pharmacy".equals(kind) ? 3000 : 10000;
    }

    private static void appendNoResult(StringBuilder sb, int radius) {
        sb.append("（附近 ").append(radius / 1000).append(" 公里内没有找到结果。")
                .append("这不等于当地没有，可能是地址落在路名上、周边没有已收录的地点，")
                .append("建议直接说城市名让用户自己搜，或让用户给一个地标）");
    }

    private void appendPois(StringBuilder sb, List<AmapClient.Poi> pois, String kind) {
        // 1. 标题按类型切换，药店和医院说法不同
        sb.append("pharmacy".equals(kind) ? "【附近药店】\n" : "【附近医院】\n");
        // 2. 最多列 5 家，再多用户也看不完
        for (int i = 0; i < Math.min(5, pois.size()); i++) {
            appendPoi(sb, i, pois.get(i));
        }
        // 3. 结尾补能力边界：只有位置，没有号源和库存
        sb.append("（以上只有位置和营业信息，没有号源与库存）");
    }

    private static void appendPoi(StringBuilder sb, int index, AmapClient.Poi p) {
        // 1. 序号和名称起头，距离有才附上
        sb.append(index + 1).append(". ").append(p.name());
        if (!p.distance().isBlank()) {
            sb.append("（").append(p.distance()).append(" 米）");
        }
        sb.append('\n');
        // 2. 地址、营业、电话三行按需输出，空字段不占行
        appendLine(sb, "地址", p.address());
        appendLine(sb, "营业", p.openTime());
        appendLine(sb, "电话", p.tel());
    }

    private static void appendLine(StringBuilder sb, String label, String value) {
        if (!value.isBlank()) {
            sb.append("   ").append(label).append("：").append(value).append('\n');
        }
    }

    private ToolResult ok(StringBuilder sb, long t0) {
        return ToolResult.ok(name(), sb.toString().trim(), System.currentTimeMillis() - t0);
    }

    private static String str(Map<String, Object> args, String key) {
        return args.get(key) == null ? "" : String.valueOf(args.get(key));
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
