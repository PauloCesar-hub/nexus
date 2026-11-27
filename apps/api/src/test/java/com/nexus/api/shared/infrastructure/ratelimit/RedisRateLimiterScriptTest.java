package com.nexus.api.shared.infrastructure.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.scripting.support.StaticScriptSource;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * ROADMAP 13.2 / ADR-064: the Lua scripts are held as TEXT. Over a ClassPathResource, every
 * execution re-checked the resource; inside the packaged jar that was one exception per request.
 * Only the source TYPE shows the difference here: in target/classes the resource is a file.
 */
class RedisRateLimiterScriptTest {

    @Test
    void bothScriptsAreStaticTextNeverAResourceCheckedPerExecution() {
        for (RedisScript<?> script : new RedisScript<?>[] {RedisRateLimiter.TOKEN_BUCKET, RedisRateLimiter.SLIDING_WINDOW}) {
            assertThat(ReflectionTestUtils.getField(script, "scriptSource")).isInstanceOf(StaticScriptSource.class);
        }
    }

    @Test
    void theTextIsTheShippedScriptAndItsShaIsStable() throws IOException {
        assertThat(RedisRateLimiter.TOKEN_BUCKET.getScriptAsString()).isEqualTo(read("ratelimit/token_bucket.lua"));
        assertThat(RedisRateLimiter.SLIDING_WINDOW.getScriptAsString()).isEqualTo(read("ratelimit/sliding_window.lua"));
        assertThat(RedisRateLimiter.TOKEN_BUCKET.getSha1()).isEqualTo(RedisRateLimiter.TOKEN_BUCKET.getSha1())
                .isNotEqualTo(RedisRateLimiter.SLIDING_WINDOW.getSha1());
    }

    private static String read(String path) throws IOException {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
