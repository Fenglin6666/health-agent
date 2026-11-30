package com.health.agent.memory;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 档案页聚合器：把账本投影（当前值）+ 统计（次数、首末时间）拼成可读的档案页。
 *
 * <p>页面关系来自 {@code configs/memory/pages.yaml}，加一页不改代码。刻意不缓存：
 * 两次 SQL 就能算完，缓存反而引入"档案页过期"这种难查的问题。
 */
@Component
public class ProfileAggregator {

    private final FactLedger ledger;
    private final List<PageSpec> specs;

    public ProfileAggregator(FactLedger ledger) {
        this.ledger = ledger;
        this.specs = loadSpecs();
    }

    public List<ProfilePage> build(String owner) {
        // 1. 先把当前值和统计合成每类条目，页面都从这里取
        Map<FactType, List<ProfilePage.Entry>> entriesByType =
                collectEntries(ledger.snapshot(owner), statsByKey(owner));

        // 2. 按配置顺序出页，没有条目的类型跳过
        List<ProfilePage> pages = new ArrayList<>();
        for (PageSpec spec : specs) {
            List<ProfilePage.Entry> entries = entriesByType.get(spec.type());
            if (entries != null) {
                pages.add(pageOf(spec, entries, entriesByType));
            }
        }
        // 3. 返回装配好的档案页
        return pages;
    }

    private Map<String, FactLedger.Stat> statsByKey(String owner) {
        // 1. 把统计按"类型|键"索引，后面按条目取次数和首末时间
        Map<String, FactLedger.Stat> stats = new HashMap<>();
        for (FactLedger.Stat s : ledger.stats(owner)) {
            stats.put(s.type().name() + "|" + s.key(), s);
        }
        // 2. 返回索引
        return stats;
    }

    /** 只收非空的页：链接只连到真实存在的页，指向空页的链接是噪声。 */
    private Map<FactType, List<ProfilePage.Entry>> collectEntries(
            Map<FactType, List<FactLedger.Value>> snapshot, Map<String, FactLedger.Stat> stats) {
        // 1. 逐页收集当前值并配上统计，空类直接跳过
        Map<FactType, List<ProfilePage.Entry>> out = new EnumMap<>(FactType.class);
        for (PageSpec spec : specs) {
            List<FactLedger.Value> values = snapshot.get(spec.type());
            if (values == null || values.isEmpty()) {
                continue;
            }
            List<ProfilePage.Entry> entries = new ArrayList<>();
            for (FactLedger.Value v : values) {
                entries.add(entryOf(v, stats.get(spec.type().name() + "|" + v.key())));
            }
            out.put(spec.type(), entries);
        }
        // 2. 返回有内容的分类条目，供出页用
        return out;
    }

    private static ProfilePage.Entry entryOf(FactLedger.Value v, FactLedger.Stat s) {
        return new ProfilePage.Entry(
                v.key(),
                v.value(),
                s == null ? 1 : s.records(),
                s == null ? v.updatedAt() : s.firstSeen(),
                s == null ? v.updatedAt() : s.lastSeen(),
                s == null ? "" : s.latestEvidence());
    }

    private ProfilePage pageOf(PageSpec spec, List<ProfilePage.Entry> entries,
                               Map<FactType, List<ProfilePage.Entry>> entriesByType) {
        // 1. 只给真实存在的页建链接，连到空页就是噪声
        List<ProfilePage.Link> links = new ArrayList<>();
        for (LinkSpec link : spec.links()) {
            if (!entriesByType.containsKey(link.type())) {
                continue;
            }
            PageSpec target = specOf(link.type());
            links.add(new ProfilePage.Link(
                    pageKey(link.type()),
                    target == null ? link.type().name() : target.title(),
                    link.relation()));
        }
        // 2. 页面时间取条目里最新的，没有条目就用当前时间
        Instant updated = entries.stream()
                .map(ProfilePage.Entry::lastSeen)
                .filter(Objects::nonNull)
                .max(Instant::compareTo)
                .orElse(Instant.now());
        // 3. 组装成一页
        return new ProfilePage(pageKey(spec.type()), spec.title(), spec.type(), entries, links, updated);
    }

    private PageSpec specOf(FactType type) {
        return specs.stream().filter(s -> s.type() == type).findFirst().orElse(null);
    }

    private static String pageKey(FactType type) {
        return "page:" + type.name().toLowerCase();
    }

    @SuppressWarnings("unchecked")
    private static List<PageSpec> loadSpecs() {
        try (InputStream in = new ClassPathResource("configs/memory/pages.yaml").getInputStream()) {
            // 1. 读 YAML 拿页定义，缺省当空列表
            Map<String, Object> root = new Yaml().load(in);
            List<Map<String, Object>> raw = (List<Map<String, Object>>) root.getOrDefault("pages", List.of());
            List<PageSpec> out = new ArrayList<>();
            // 2. 逐页解析类型、标题和它指向的链接
            for (Map<String, Object> p : raw) {
                FactType type = FactType.valueOf(String.valueOf(p.get("type")));
                List<Map<String, Object>> links = (List<Map<String, Object>>) p.getOrDefault("links", List.of());
                List<LinkSpec> linkSpecs = new ArrayList<>();
                for (Map<String, Object> l : links) {
                    linkSpecs.add(new LinkSpec(
                            FactType.valueOf(String.valueOf(l.get("type"))),
                            String.valueOf(l.get("relation"))));
                }
                out.add(new PageSpec(type, String.valueOf(p.get("title")), linkSpecs));
            }
            // 3. 返回解析好的页规格
            return out;
        } catch (Exception e) {
            // 配置错就起不来，别带着空档案页跑——那种问题只会表现为"页面怎么什么都没有"
            throw new IllegalStateException("failed to load configs/memory/pages.yaml", e);
        }
    }

    private record PageSpec(FactType type, String title, List<LinkSpec> links) {}

    private record LinkSpec(FactType type, String relation) {}
}
