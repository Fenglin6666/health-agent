package com.health.agent.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 高德 Web 服务客户端。
 *
 * <p>放在 integration 包而不是 knowledge：knowledge 是"医学知识"的出口，
 * 这里是"地理位置"的出口，语义不同。架构规则里两者都算合法的外部出口。
 *
 * <p>能力边界（重要）：高德只给"有什么店、在哪、几点开门"，
 * **没有库存、没有挂号**。所以只能说"附近有这几家药店"，不能说"这家有货"。
 */
@Component
public class AmapClient {

    private static final Logger log = LoggerFactory.getLogger(AmapClient.class);

    private static final String BASE = "https://restapi.amap.com/v3";

    /** 高德 POI 类型码。 */
    public static final String TYPE_PHARMACY = "090601";
    public static final String TYPE_HOSPITAL = "090100";

    private final HttpClient http;
    private final ObjectMapper mapper;
    private final String key;

    public AmapClient(ObjectMapper mapper,
                      @Value("${ha.amap.key:}") String key) {
        // 1. 存下依赖和 key，后续每次请求都要用
        this.mapper = mapper;
        this.key = key;
        // 2. 建带连接超时的 HTTP 客户端，避免首次调用卡住
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        // 3. 启动日志只说 key 有没有配，不打 key 本身
        log.info("amap client ready: keyPresent={}", key != null && !key.isBlank());
    }

    public boolean available() {
        return key != null && !key.isBlank();
    }

    /** 周边搜索。坐标是 GCJ-02（高德坐标系）。 */
    public List<Poi> around(Point point, String keywords, String type, int radius) {
        // 1. 没配 key 就不发请求，直接回空，调用方会提示地图未配置
        if (!available()) {
            return List.of();
        }
        // 2. 拼周边搜索 URL，半径夹在 500m~50km，关键词和类型按需附加
        String location = "%.6f,%.6f".formatted(point.lng(), point.lat());
        String url = "%s/place/around?key=%s&location=%s&radius=%d&offset=10&page=1&extensions=all".formatted(
                BASE, key, location, Math.min(Math.max(radius, 500), 50000));
        if (keywords != null && !keywords.isBlank()) {
            url += "&keywords=" + URLEncoder.encode(keywords, StandardCharsets.UTF_8);
        }
        if (type != null && !type.isBlank()) {
            url += "&types=" + type;
        }

        // 3. 请求失败当没结果，别让异常冒到对话层
        JsonNode root = get(url);
        if (root == null) {
            return List.of();
        }
        // 4. 逐个 POI 抽字段，营业时间在 biz_ext 里要单独取
        List<Poi> pois = new ArrayList<>();
        for (JsonNode p : root.path("pois")) {
            pois.add(new Poi(
                    text(p, "name"),
                    text(p, "address"),
                    text(p, "distance"),
                    text(p, "tel"),
                    bizExt(p, "open_time"),
                    text(p, "type"),
                    coord(p, 0),
                    coord(p, 1)
            ));
        }
        return pois;
    }

    /** GCJ-02 坐标点。 */
    public record Point(double lat, double lng) {}

    /** 地址 → 经纬度。用户说"朝阳区望京"时用。 */
    public Optional<Geo> geocode(String address) {
        // 1. 没配 key 或地址为空就不查
        if (!available() || address == null || address.isBlank()) {
            return Optional.empty();
        }
        // 2. 地址编码成经纬度，中文在 URL 里要转义
        String url = "%s/geocode/geo?key=%s&address=%s".formatted(
                BASE, key, URLEncoder.encode(address, StandardCharsets.UTF_8));
        JsonNode root = get(url);
        if (root == null || root.path("geocodes").isEmpty()) {
            return Optional.empty();
        }
        // 3. 高德返回 "lng,lat"，这里换回 lat/lng 的顺序
        JsonNode g = root.path("geocodes").get(0);
        String loc = text(g, "location");
        String[] parts = loc.split(",");
        if (parts.length != 2) {
            return Optional.empty();
        }
        // 4. 数字解析失败也当没查到，不把半个坐标传下去
        try {
            return Optional.of(new Geo(
                    Double.parseDouble(parts[1]),
                    Double.parseDouble(parts[0]),
                    text(g, "formatted_address"),
                    text(g, "city")));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    private JsonNode get(String url) {
        try {
            // 1. 6 秒超时，地理接口慢过这个就没必要等
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(6))
                    .GET()
                    .build();
            // 2. HTTP 层失败只记 warn 返回 null，由调用方决定怎么措辞
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 400) {
                log.warn("amap http {}", response.statusCode());
                return null;
            }
            // 3. 高德业务错误是 200 + status!=1，不单独判会把错误响应当成数据
            JsonNode root = mapper.readTree(response.body());
            if (!"1".equals(root.path("status").asText())) {
                log.warn("amap error: {} {}", root.path("infocode").asText(), root.path("info").asText());
                return null;
            }
            return root;
        } catch (IOException | InterruptedException e) {
            // 4. 中断恢复标记，网络异常统一降级成 null
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("amap call failed: {}", e.getMessage());
            return null;
        }
    }

    /** 高德字段经常是 [] 而不是 ""，统一转成字符串。 */
    private static String text(JsonNode node, String field) {
        // 1. 缺字段或 null 一律当空串，后面拼输出不用再判
        JsonNode v = node.path(field);
        if (v.isMissingNode() || v.isNull()) {
            return "";
        }
        // 2. 空值常是 []，取第一个元素；其余类型直接转字符串
        if (v.isArray()) {
            return v.isEmpty() ? "" : v.get(0).asText("");
        }
        return v.asText("");
    }

    /** 坐标 → 城市名。天气接口要城市，用户设过定位就不该再问他。 */
    public Optional<String> cityOf(double lat, double lng) {
        // 1. 没配 key 就不查
        if (!available()) {
            return Optional.empty();
        }
        // 2. 逆地理编码，坐标顺序是 lng,lat
        String location = "%.6f,%.6f".formatted(lng, lat);
        String url = "%s/geocode/regeo?key=%s&location=%s".formatted(BASE, key, location);
        JsonNode root = get(url);
        if (root == null) {
            return Optional.empty();
        }
        // 3. 直辖市的 city 字段为空，退到 province；都空就当查不到
        JsonNode comp = root.path("regeocode").path("addressComponent");
        String city = text(comp, "city");
        if (city.isBlank()) {
            city = text(comp, "province");
        }
        return city.isBlank() ? Optional.empty() : Optional.of(city);
    }

    /**
     * 天气预报。city 传城市名或 adcode 都行。
     *
     * <p>用 extensions=all 拿未来几天，而不是只有实况——科普 agent 要的是"这几天怎么穿"，
     * 只给当前温度没法回答。
     */
    public List<Weather> weather(String city) {
        // 1. 没配 key 或没城市就不查
        if (!available() || city == null || city.isBlank()) {
            return List.of();
        }
        // 2. 用 extensions=all 拿未来几天，只给实况回答不了"这几天怎么穿"
        String url = "%s/weather/weatherInfo?key=%s&city=%s&extensions=all".formatted(
                BASE, key, URLEncoder.encode(city, StandardCharsets.UTF_8));
        JsonNode root = get(url);
        if (root == null) {
            return List.of();
        }
        // 3. 最多取 3 天够了；风向风力拼成一句人话
        List<Weather> out = new ArrayList<>();
        for (JsonNode f : root.path("forecasts")) {
            for (JsonNode c : f.path("casts")) {
                out.add(new Weather(
                        text(c, "date"),
                        text(c, "dayweather"),
                        text(c, "nightweather"),
                        text(c, "daytemp"),
                        text(c, "nighttemp"),
                        text(c, "daywind") + "风" + text(c, "daypower") + "级"));
                if (out.size() >= 3) {
                    return out;
                }
            }
        }
        return out;
    }

    private static String bizExt(JsonNode node, String field) {
        // 1. 没有 biz_ext 对象就当没有扩展字段
        JsonNode ext = node.path("biz_ext");
        if (!ext.isObject()) {
            return "";
        }
        // 2. 有就从里面取，字段缺失由 text 兜底
        return text(ext, field);
    }

    private static String coord(JsonNode node, int index) {
        // 1. 取出 location 再按逗号拆成经纬度
        String loc = text(node, "location");
        String[] parts = loc.split(",");
        // 2. 缺一半就当没有，不返回半截坐标
        return parts.length == 2 ? parts[index] : "";
    }

    public record Poi(String name, String address, String distance, String tel,
                      String openTime, String type, String lat, String lng) {}

    public record Geo(double lat, double lng, String formattedAddress, String city) {}

    public record Weather(String date, String dayWeather, String nightWeather,
                          String dayTemp, String nightTemp, String wind) {}
}
