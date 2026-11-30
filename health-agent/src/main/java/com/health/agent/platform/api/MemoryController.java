package com.health.agent.platform.api;

import com.health.agent.memory.Contradiction;
import com.health.agent.memory.ContradictionStore;
import com.health.agent.memory.DigestBuilder;
import com.health.agent.memory.FactLedger;
import com.health.agent.memory.HabitStore;
import com.health.agent.memory.ProfileAggregator;
import com.health.agent.memory.ProfilePage;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 记忆档案与矛盾处理：档案页、待确认矛盾、确认/驳回。
 */
@RestController
@RequestMapping("/api/v1/memory")
public class MemoryController {

    private final ProfileAggregator aggregator;
    private final ContradictionStore contradictions;
    private final DigestBuilder digestBuilder;
    private final FactLedger ledger;
    private final HabitStore habits;

    public MemoryController(ProfileAggregator aggregator,
                            ContradictionStore contradictions,
                            DigestBuilder digestBuilder,
                            FactLedger ledger,
                            HabitStore habits) {
        this.aggregator = aggregator;
        this.contradictions = contradictions;
        this.digestBuilder = digestBuilder;
        this.ledger = ledger;
        this.habits = habits;
    }

    @GetMapping("/profile")
    public Map<String, Object> profile(
            @RequestParam(defaultValue = "default") String tenantId,
            @RequestParam(defaultValue = "local") String userId) {
        String owner = owner(tenantId, userId);
        List<ProfilePage> pages = aggregator.build(owner);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("owner", owner);
        out.put("page_count", pages.size());
        out.put("pages", pages);
        out.put("digest", digestBuilder.build(owner));
        out.put("open_contradictions", contradictions.open(owner).size());
        return out;
    }

    @GetMapping("/contradictions")
    public Map<String, Object> list(
            @RequestParam(defaultValue = "default") String tenantId,
            @RequestParam(defaultValue = "local") String userId,
            @RequestParam(defaultValue = "open") String status,
            @RequestParam(defaultValue = "20") int limit) {
        String owner = owner(tenantId, userId);
        List<Contradiction> rows = "open".equalsIgnoreCase(status)
                ? contradictions.open(owner)
                : contradictions.list(owner, limit);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("owner", owner);
        out.put("count", rows.size());
        out.put("items", rows);
        return out;
    }

    @PostMapping("/contradictions/{id}/resolve")
    public Map<String, Object> resolve(@PathVariable long id,
                                       @RequestParam(defaultValue = "RESOLVED") String status) {
        Contradiction.Status target;
        try {
            target = Contradiction.Status.valueOf(status.toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("status 只能是 RESOLVED / DISMISSED");
        }
        boolean ok = contradictions.resolve(id, target);
        return Map.of("ok", ok, "id", id, "status", target.name());
    }

    /**
     * 清空患者画像：账本 + 投影 + 矛盾 + 习惯层，不删对话。
     *
     * @param tenantId 租户
     * @param userId   用户
     * @return 清理结果与清空后的摘要
     */
    @DeleteMapping("/profile")
    public Map<String, Object> clearProfile(
            @RequestParam(defaultValue = "default") String tenantId,
            @RequestParam(defaultValue = "local") String userId) {
        String owner = owner(tenantId, userId);
        int facts = ledger.clear(owner);
        int conflicts = contradictions.clear(owner);
        habits.clear(owner);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("owner", owner);
        out.put("facts_cleared", facts);
        out.put("contradictions_cleared", conflicts);
        // 清完立刻回读一次：让前端拿到"现在的画像确实空了"，而不是假设它空了
        out.put("digest", digestBuilder.build(owner));
        return out;
    }

    /** 账本总条数 + 投影一致性，运维用。 */
    @GetMapping("/stats")
    public Map<String, Object> stats() {
        return Map.of(
                "ledger_entries", ledger.size(),
                "contradictions", contradictions.count());
    }

    private static String owner(String tenantId, String userId) {
        return tenantId + ":" + userId;
    }
}
