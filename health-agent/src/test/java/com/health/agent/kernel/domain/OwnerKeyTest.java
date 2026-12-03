package com.health.agent.kernel.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 归属键拼法：三段、账号不能为空、段内不许有冒号。 */
class OwnerKeyTest {

    @Test
    void anAccountGetsThreeSegments() {
        assertEquals("t1:acc-1:self", OwnerKey.ofAccount("t1", "acc-1"));
    }

    @Test
    void aMissingTenantFallsBackToDefault() {
        assertEquals("default:acc-1:self", OwnerKey.ofAccount(null, "acc-1"));
    }

    @Test
    void anEmptyAccountIsRejected() {
        // 匿名没有位置了（ADR-0014）：空账号是写错了，不是一种状态
        assertThrows(IllegalArgumentException.class, () -> OwnerKey.ofAccount("t1", null));
        assertThrows(IllegalArgumentException.class, () -> OwnerKey.ofAccount("t1", "  "));
    }

    @Test
    void aColonInsideASegmentIsRejected() {
        // 放进去会读成四段，"这条事实归谁"从此说不清，而且不会报错
        assertThrows(IllegalArgumentException.class, () -> OwnerKey.ofAccount("t1", "a:b"));
    }
}
