package io.github.luckybearbear.forge.starter.security;

import io.github.luckybearbear.forge.platform.security.TenantContextHolder;
import io.github.luckybearbear.forge.platform.security.TenantIgnore;
import io.github.luckybearbear.forge.platform.security.token.StoredToken;
import io.github.luckybearbear.forge.platform.security.token.TokenGrant;
import io.github.luckybearbear.forge.platform.security.token.TokenStore;
import io.github.luckybearbear.forge.platform.test.AbstractIntegrationTest;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.ResponseErrorHandler;
import org.springframework.web.client.RestTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 引入 forge-security-starter 即得：无状态 SecurityFilterChain（401/403 → Result 统一体）、
 * RedisTokenStore（真实 redis:8-alpine 容器，经 platform-test REDIS @ServiceConnection 直连）、
 * TokenAuthFilter 注链（认证 + 租户填充 + 滑动续期）、@TenantIgnore AOP（平台视角）。
 */
@SpringBootTest(classes = SecurityStarterIntegrationTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SecurityStarterIntegrationTest extends AbstractIntegrationTest {

    @SpringBootApplication
    static class TestApp {
        @RestController
        static class ProbeController {
            @GetMapping("/probe/secure")
            String secure() {
                return "tenant=" + TenantContextHolder.getTenantId().orElse("none");
            }

            @GetMapping("/probe/open")
            @TenantIgnore
            String open() {
                return "ignore=" + TenantContextHolder.isIgnore();
            }

            /** admin 面探针（路径硬编码 /admin-api/**——链门槛匹配按路径，与包前缀机制无关）。 */
            @GetMapping("/admin-api/probe/dict")
            String adminApiDict() {
                return "admin-ok";
            }
        }
    }

    @Autowired TokenStore tokenStore;
    @Autowired StringRedisTemplate stringRedisTemplate;
    @LocalServerPort int port;

    // Boot 4 无 TestRestTemplate：裸 RestTemplate + 透传 handler（不抛 4xx/5xx），
    // 沿用 forge-spring-boot-starter StarterSmokeTest 的既有模式。
    RestTemplate rest = noThrowRestTemplate();

    private static RestTemplate noThrowRestTemplate() {
        RestTemplate restTemplate = new RestTemplate();
        restTemplate.setErrorHandler(new ResponseErrorHandler() {
            @Override
            public boolean hasError(ClientHttpResponse response) {
                return false;
            }
        });
        return restTemplate;
    }

    @Test
    void unauthenticatedGets401Result() {
        ResponseEntity<String> response = rest.getForEntity(url("/probe/secure"), String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(401);
        assertThat(response.getBody()).contains("FORGE-0401");
    }

    @Test
    void validTokenAuthenticatesAndFillsTenant() {
        // Redis 类路径在（starter 带 data-redis）→ 必须装配 RedisTokenStore；
        // 不断言类型则 InMemory 兜底静默通过（条件评估报告实证过该风险）
        assertThat(tokenStore).isInstanceOf(RedisTokenStore.class);

        StoredToken stored = tokenStore.create(grant("u-1", "t-7"), Duration.ofHours(8));

        ResponseEntity<String> response = rest.exchange(url("/probe/secure"),
                org.springframework.http.HttpMethod.GET,
                new HttpEntity<>(bearer(stored.token())), String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).contains("tenant=t-7");
    }

    @Test
    void revokedTokenRejected() {
        StoredToken stored = tokenStore.create(grant("u-2", "t-7"), Duration.ofHours(8));
        assertThat(rest.exchange(url("/probe/secure"), org.springframework.http.HttpMethod.GET,
                new HttpEntity<>(bearer(stored.token())), String.class).getStatusCode().value()).isEqualTo(200);

        tokenStore.revoke(stored.token());

        ResponseEntity<String> rejected = rest.exchange(url("/probe/secure"),
                org.springframework.http.HttpMethod.GET,
                new HttpEntity<>(bearer(stored.token())), String.class);
        assertThat(rejected.getStatusCode().value()).isEqualTo(401);
        assertThat(rejected.getBody()).contains("FORGE-0401");
    }

    @Test
    void tenantIgnoreAnnotationActivatesPlatformView() {
        // 默认 permit-all 不含 /probe/open：以有效 token 访问，验证注解本身切换平台视角
        StoredToken stored = tokenStore.create(grant("u-3", "t-7"), Duration.ofHours(8));

        ResponseEntity<String> response = rest.exchange(url("/probe/open"),
                org.springframework.http.HttpMethod.GET,
                new HttpEntity<>(bearer(stored.token())), String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).contains("ignore=true");
    }

    /**
     * /admin-api/** 链门槛放宽为 authenticated（tenant-admin-console-identity spec §3.1，修订
     * Task 6 评审 Important-2 的 hasAuthority("PLATFORM") 历史裁定）：MEMBER token（业务
     * authorities，无 PLATFORM）→ 200；PLATFORM token（identity adminLogin grant 形态）→ 200；
     * 无 token → 401 FORGE-0401。平台面收敛不再由链承担——各平台控制器显式
     * {@code @PreAuthorize} 加固 + demo 全装配 classpath 的架构钉子测试防漏
     * （AdminControllerAuthorityPinTest）。login 例外路径（/admin-api/auth/login 在 permitAll
     * 默认项、先于门槛匹配）不回归——匿名非 403。
     */
    @Test
    void adminApiRequiresAuthentication() {
        // MEMBER（业务 authority、无 PLATFORM）→ 200：链只设认证门槛，租户身份可达 admin 面
        StoredToken member = tokenStore.create(memberGrant("u-admin-1", "t-7"), Duration.ofHours(8));
        ResponseEntity<String> memberAllowed = rest.exchange(url("/admin-api/probe/dict"),
                org.springframework.http.HttpMethod.GET,
                new HttpEntity<>(bearer(member.token())), String.class);
        assertThat(memberAllowed.getStatusCode().value()).isEqualTo(200);
        assertThat(memberAllowed.getBody()).contains("admin-ok");

        // PLATFORM（adminLogin grant 形态：authorities=[PLATFORM]）→ 200（回归不破）
        StoredToken platform = tokenStore.create(platformGrant("u-admin-2"), Duration.ofHours(8));
        ResponseEntity<String> platformAllowed = rest.exchange(url("/admin-api/probe/dict"),
                org.springframework.http.HttpMethod.GET,
                new HttpEntity<>(bearer(platform.token())), String.class);
        assertThat(platformAllowed.getStatusCode().value()).isEqualTo(200);
        assertThat(platformAllowed.getBody()).contains("admin-ok");

        // 无 token → 401 统一体（authenticated 门禁语义保留）
        ResponseEntity<String> anonymous = rest.getForEntity(url("/admin-api/probe/dict"), String.class);
        assertThat(anonymous.getStatusCode().value()).isEqualTo(401);
        assertThat(anonymous.getBody()).contains("FORGE-0401");

        // 登录例外不受门槛影响（permitAll 先匹配）：真实匿名请求（无 Authorization 头——评审 I-1
        // 修正：误带 token 会失去证明力，authenticated() 下带 token 同样非 403，假绿）。断言非
        // 401/非 403：401/403 说明链拒了匿名请求（permitAll 失效）；预期落到 404（TestApp 无该
        // GET 控制器，permitAll 放行后进入 MVC 分发无 handler）——permitAll 先匹配的稳定信号
        ResponseEntity<String> anonymousLogin = rest.getForEntity(url("/admin-api/auth/login"), String.class);
        assertThat(anonymousLogin.getStatusCode().value()).isNotIn(401, 403);
    }

    @Test
    void refreshDoesNotResurrectRevokedToken() {
        // refresh Lua 条件写原子化（2b 前置加固）：GET 存在才 SET——revoke 后 refresh
        // 不得重建键（复活即已吊销 token 重新可用，GET→SET 窗口内吊销亦不可复活）
        StoredToken stored = tokenStore.create(grant("u-4", "t-7"), Duration.ofHours(8));
        tokenStore.revoke(stored.token());
        tokenStore.refresh(stored.token(), Duration.ofHours(8));
        assertThat(stringRedisTemplate.hasKey(RedisTokenStore.KEY_PREFIX + stored.token())).isFalse();
        assertThat(tokenStore.resolve(stored.token())).isEmpty();
    }

    @Test
    void refreshRenewsExistingKeyTtlAndExpiry() {
        StoredToken stored = tokenStore.create(grant("u-5", "t-7"), Duration.ofSeconds(5));
        tokenStore.refresh(stored.token(), Duration.ofHours(1));
        // 既有键续期：键 TTL 由脚本 PX 重设为长窗口，值内 expiresAt 前移（滑动续期语义不变）
        assertThat(stringRedisTemplate.getExpire(RedisTokenStore.KEY_PREFIX + stored.token(),
                TimeUnit.SECONDS)).isGreaterThan(1800L);
        assertThat(tokenStore.resolve(stored.token()))
                .hasValueSatisfying(renewed -> assertThat(renewed.expiresAt()).isAfter(stored.expiresAt()));
    }

    private static TokenGrant grant(String userId, String tenantId) {
        return new TokenGrant(userId, tenantId, "USER", Set.of("x"));
    }

    private static TokenGrant platformGrant(String userId) {
        return new TokenGrant(userId, null, "PLATFORM", Set.of("PLATFORM"));
    }

    private static TokenGrant memberGrant(String userId, String tenantId) {
        return new TokenGrant(userId, tenantId, "MEMBER", Set.of("x"));
    }

    private static HttpHeaders bearer(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        return headers;
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
