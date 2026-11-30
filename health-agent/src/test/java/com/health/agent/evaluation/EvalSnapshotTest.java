package com.health.agent.evaluation;

import com.health.agent.llm.LlmProperties;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 快照必须稳定且能区分配置——它一旦退化成时间戳，基线就变成"跟另一套配置比"。
 */
class EvalSnapshotTest {

    private static LlmProperties props(String manager, String execute) {
        return new LlmProperties("http://localhost:8081/v1", "", manager, execute, 60, 1, false, "");
    }

    @Test
    void snapshot_is_stable_across_calls() {
        EvalSnapshot snapshot = new EvalSnapshot(props("deepseek-chat", "deepseek-chat"));
        assertThat(snapshot.of()).isEqualTo(snapshot.of());
    }

    @Test
    void snapshot_carries_model_names() {
        EvalSnapshot snapshot = new EvalSnapshot(props("fast-model", "strong-model"));
        assertThat(snapshot.of()).contains("fast-model").contains("strong-model");
    }

    @Test
    void prompt_hash_is_computed_not_placeholder() {
        EvalSnapshot snapshot = new EvalSnapshot(props("m", "m"));
        assertThat(snapshot.of()).doesNotContain("p=unknown");
    }
}
