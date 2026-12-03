package com.health.agent.kernel.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 归属键拼法：三段、匿名无键、段内不许有冒号。 */
class OwnerKeyTest {

    @Test
    void anAccountGetsThreeSegments() {
        assertEquals("t1:acc-1:self", OwnerKey.ofAccount("t1", "acc-1").orElseThrow());
    }

    @Test
    void aMissingTenantFallsBackToDefault() {
        assertEquals("default:acc-1:self", OwnerKey.ofAccount(null, "acc-1").orElseThrow());
    }

    @Test
    void noAccountMeansNoKey() {
        assertTrue(OwnerKey.ofAccount("t1", null).isEmpty());
        assertTrue(OwnerKey.ofAccount("t1", "  ").isEmpty());
    }

    @Test
    void aColonInsideASegmentIsRejected() {
        // 放进去会读成四段，"这条事实归谁"从此说不清，而且不会报错
        assertThrows(IllegalArgumentException.class, () -> OwnerKey.ofAccount("t1", "a:b"));
    }
}
