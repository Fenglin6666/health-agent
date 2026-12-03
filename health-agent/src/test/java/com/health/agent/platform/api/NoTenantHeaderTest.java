package com.health.agent.platform.api;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 租户头必须真的不存在了，而不是"还在读只是不起作用"。
 *
 * <p>这条检查写成测试是因为人力 grep 会漏：留着某个端点读它，下次有人接回"按头筛会话"就没人发现。
 */
class NoTenantHeaderTest {

    @Test
    void noSourceFileReadsTheTenantHeader() throws IOException {
        Path main = Path.of("src/main/java");
        assertThat(main).exists();

        try (Stream<Path> files = Files.walk(main)) {
            List<String> offenders = files
                    .filter(p -> p.toString().endsWith(".java"))
                    .filter(NoTenantHeaderTest::mentionsTenantHeader)
                    .map(Path::toString)
                    .toList();

            assertThat(offenders).as("这些文件还在碰 X-Tenant-Id").isEmpty();
        }
    }

    private static boolean mentionsTenantHeader(Path file) {
        try {
            return Files.readString(file).contains("X-Tenant-Id");
        } catch (IOException e) {
            throw new IllegalStateException("读不了 " + file, e);
        }
    }
}
