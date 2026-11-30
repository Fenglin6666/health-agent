package com.health.agent.platform.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.health.agent.kernel.app.AgentKernel;
import com.health.agent.kernel.infra.LlmClient;
import com.health.agent.kernel.infra.Tool;
import com.health.agent.kernel.infra.ToolRegistry;
import com.health.agent.kernel.infra.Tracer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * 内核与领域服务的装配；domain 包刻意零框架依赖，单测不需要容器。
 */
@Configuration
public class KernelConfig {

    @Bean
    public Tracer tracer() {
        return new Tracer();
    }

    @Bean
    public ToolRegistry toolRegistry(List<Tool> tools) {
        // 1. 建注册表，把容器里所有 Tool Bean 一次性注册进去
        ToolRegistry registry = new ToolRegistry();
        tools.forEach(registry::register);
        // 2. 返回装配好的注册表给内核用
        return registry;
    }

    @Bean
    public AgentKernel agentKernel(LlmClient llm, ToolRegistry tools, Tracer tracer, AgentProperties props) {
        // historyWindow 是"每次调模型带多少条历史"，不是会话轮次上限
        return new AgentKernel(llm, tools, tracer, props.historyWindow());
    }

}
