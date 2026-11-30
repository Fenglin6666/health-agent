package com.health.agent.evaluation;

import com.health.agent.llm.LlmProperties;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;

/**
 * 跑批快照：模型名 + 全部 prompt 内容哈希。
 *
 * <p>基线只对同一快照有效——换了模型或改了一个字的 prompt，上次的通过率就不再可比，
 * 拿它当基线会把"配置变了"误判成"退步了"。
 */
@Component
public class EvalSnapshot {

    private static final String PROMPT_PATTERN = "classpath*:prompts/**/*.md";

    private final LlmProperties llm;
    private final ResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();

    public EvalSnapshot(LlmProperties llm) {
        this.llm = llm;
    }

    /** 当前配置指纹，形如 {@code m=deepseek-chat e=deepseek-chat p=1a2b3c4d}。 */
    public String of() {
        // 1. 模型名直接拼进去，换模型后旧基线自动失效
        // 2. prompt 哈希取前 8 位，够区分版本又不会撑爆 snapshot 字段
        return "m=" + llm.modelManager() + " e=" + llm.modelExecute() + " p=" + promptHash();
    }

    private String promptHash() {
        try {
            // 1. 按路径排序，文件枚举顺序不稳定，不排序会得到随机哈希
            Resource[] found = resolver.getResources(PROMPT_PATTERN);
            Arrays.sort(found, Comparator.comparing(r -> String.valueOf(r.getFilename())));
            // 2. 内容逐份喂进摘要，文件名也喂——改名同样是一次变更
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (Resource r : found) {
                md.update(String.valueOf(r.getFilename()).getBytes(StandardCharsets.UTF_8));
                md.update(r.getInputStream().readAllBytes());
            }
            return HexFormat.of().formatHex(md.digest()).substring(0, 8);
        } catch (IOException | NoSuchAlgorithmException e) {
            // 3. 算不出来就明说，不要用一个假哈希让基线看起来有效
            return "unknown";
        }
    }
}
