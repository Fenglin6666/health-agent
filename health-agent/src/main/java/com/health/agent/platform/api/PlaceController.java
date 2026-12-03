package com.health.agent.platform.api;

import com.health.agent.integration.AmapClient;
import com.health.agent.platform.identity.RequestIdentity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 地点查询入口：/geocode 地址转坐标，/nearby 按坐标找店，供前端直接调用。
 */
@RestController
@RequestMapping("/api/v1/places")
public class PlaceController {

    private final AmapClient amap;
    private final RequestIdentity identity;

    public PlaceController(AmapClient amap, RequestIdentity identity) {
        this.amap = amap;
        this.identity = identity;
    }

    @GetMapping("/nearby")
    public Map<String, Object> nearby(@RequestParam double lat,
                                      @RequestParam double lng,
                                      @RequestParam(defaultValue = "pharmacy") String kind,
                                      @RequestParam(defaultValue = "3000") int radius,
                                      @RequestHeader(value = "Authorization", required = false) String auth) {
        // 0. 这一条要花高德配额，不登录不给用（ADR-0014）
        identity.caller(auth);
        // 1. kind 只区分医院和药店，其余一律按药店处理
        String type = "hospital".equalsIgnoreCase(kind)
                ? AmapClient.TYPE_HOSPITAL
                : AmapClient.TYPE_PHARMACY;

        // 2. 以给定坐标为圆心、按半径找周边 POI
        List<AmapClient.Poi> pois = amap.around(new AmapClient.Point(lat, lng), "", type, radius);

        // 3. 组装响应，最多取前 10 条，字段对齐前端展示
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("kind", kind);
        out.put("count", pois.size());
        out.put("items", pois.stream().limit(10).map(p -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", p.name());
            item.put("address", p.address());
            item.put("distance_m", p.distance());
            item.put("tel", p.tel());
            item.put("open_time", p.openTime());
            item.put("lat", p.lat());
            item.put("lng", p.lng());
            return item;
        }).toList());
        // 4. 明确边界：只给位置和营业信息，不承诺库存与挂号
        out.put("note", "只含位置与营业信息，不含库存与挂号");
        return out;
    }

    @GetMapping("/geocode")
    public Map<String, Object> geocode(@RequestParam String address,
                                       @RequestHeader(value = "Authorization", required = false) String auth) {
        // 同 nearby：解析一次就是一次配额
        identity.caller(auth);
        // 1. 先试转坐标，转不出来给一句能照着改的提示，而不是空结果
        Map<String, Object> out = new LinkedHashMap<>();
        var geo = amap.geocode(address);
        if (geo.isEmpty()) {
            out.put("found", false);
            out.put("message", "没有解析出坐标，换一个更具体的地址试试（如「朝阳区望京」）");
            return out;
        }
        // 2. 成功就回填坐标、标准地址和城市，前端直接可用
        out.put("found", true);
        out.put("lat", geo.get().lat());
        out.put("lng", geo.get().lng());
        out.put("formatted_address", geo.get().formattedAddress());
        out.put("city", geo.get().city());
        return out;
    }

    @GetMapping("/status")
    public Map<String, Object> status(
            @RequestHeader(value = "Authorization", required = false) String auth) {
        identity.caller(auth);
        return Map.of("configured", amap.available());
    }
}
