package com.health.agent.kernel.api;

/**
 * 一次用户输入的总预算：步数 + 截止时刻，跨 agent 共享，交接时扣减。
 */
public record RunBudget(int maxSteps, long deadlineAt) {

    public static RunBudget of(int maxSteps, long deadlineMs) {
        return new RunBudget(maxSteps, System.currentTimeMillis() + deadlineMs);
    }

    public boolean expired() {
        return System.currentTimeMillis() >= deadlineAt;
    }

    public long remainingMs() {
        return Math.max(0, deadlineAt - System.currentTimeMillis());
    }

    /** 扣掉已经花掉的步数，截止时刻不变。 */
    public RunBudget spend(int steps) {
        // 预算按"一轮对话"共享而非每 agent 独立：否则 A→B→C 步数相加，延迟成本乘三还互相踢皮球。
        return new RunBudget(Math.max(0, maxSteps - Math.max(0, steps)), deadlineAt);
    }

    public boolean exhausted() {
        return maxSteps <= 0 || expired();
    }
}
