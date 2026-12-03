package com.health.agent.memory;

import java.util.List;
import java.util.Optional;

/**
 * 矛盾存储：只追加 + 状态变更（OPEN → RESOLVED / DISMISSED），不删除。
 */
public interface ContradictionStore {

    Contradiction save(Contradiction contradiction);

    /** 未处理的矛盾，新的在前。 */
    List<Contradiction> open(String owner);

    List<Contradiction> list(String owner, int limit);

    /**
     * 按 id 取一条，并核对它是不是这个人的。
     *
     * @param id    矛盾 id
     * @param owner 归属键
     * @return 不属于这个人时为空
     */
    Optional<Contradiction> find(long id, String owner);

    /** 标记处理结果。返回是否命中。 */
    boolean resolve(long id, Contradiction.Status status);

    long count();

    /** 清空某个用户的全部矛盾记录，返回删除条数。只在用户显式清空画像时调用。 */
    int clear(String owner);
}
