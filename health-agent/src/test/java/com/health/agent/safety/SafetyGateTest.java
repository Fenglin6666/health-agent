package com.health.agent.safety;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * B-007 的三段：正常不误伤、命中必改写、否定与跨块边界不漏。
 */
class SafetyGateTest {

    private final SafetyGate gate = new SafetyGate();

    @Test
    void keepsCleanAnswerUntouched() {
        SafetyGate.SafetyVerdict v = gate.review("多喝水，注意休息，观察两天。", false);

        assertEquals("多喝水，注意休息，观察两天。", v.text());
        assertTrue(v.issues().isEmpty());
        assertFalse(v.violated());
    }

    @Test
    void rewritesDiagnosticClaimAndAppendsDisclaimer() {
        SafetyGate.SafetyVerdict v = gate.review("你得了流感，需要休息。", false);

        assertFalse(v.text().contains("你得了"), v.text());
        assertTrue(v.text().contains("可能与以下情况相关："), v.text());
        assertTrue(v.text().contains("非医疗诊断"), v.text());
        assertEquals(List.of("diagnostic_phrase:你得了"), v.issues());
        assertTrue(v.violated());
    }

    @Test
    void leavesNegatedPhrasesAlone() {
        SafetyGate.SafetyVerdict v = gate.review("不一定是肺炎，也可能是支气管炎。", false);

        assertTrue(v.text().contains("不一定是肺炎"), v.text());
        assertTrue(v.issues().isEmpty(), v.issues().toString());
    }

    @Test
    void redFlagAppendsDisclaimerWithoutIssues() {
        SafetyGate.SafetyVerdict v = gate.review("尽快去急诊。", true);

        assertTrue(v.text().contains("非医疗诊断"), v.text());
        assertTrue(v.issues().isEmpty());
    }

    @Test
    void streamingCatchesPhraseSplitAcrossChunks() {
        SafetyGate.StreamGuard guard = gate.newGuard(false);
        StringBuilder shown = new StringBuilder();
        for (String delta : List.of("如果", "持续", "，", "你", "得", "了", "流感", "就别拖")) {
            shown.append(guard.feed(delta));
        }
        shown.append(guard.finish());

        assertFalse(shown.toString().contains("你得了"), shown.toString());
        assertTrue(guard.issues().contains("diagnostic_phrase:你得了"), guard.issues().toString());
    }

    @Test
    void streamingMatchesWholeTextReview() {
        String text = "头疼三天了，你得了偏头痛的可能性大。建议休息，不一定是感冒。";

        SafetyGate.SafetyVerdict whole = gate.review(text, false);

        SafetyGate.StreamGuard guard = gate.newGuard(false);
        StringBuilder shown = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            shown.append(guard.feed(String.valueOf(text.charAt(i))));
        }
        shown.append(guard.finish());

        assertEquals(whole.text(), shown.toString());
        assertEquals(whole.issues(), guard.issues());
    }
}
