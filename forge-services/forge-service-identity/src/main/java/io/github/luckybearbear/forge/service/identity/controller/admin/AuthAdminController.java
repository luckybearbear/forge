package io.github.luckybearbear.forge.service.identity.controller.admin;

import io.github.luckybearbear.forge.contract.authorization.MenuNodeDTO;
import io.github.luckybearbear.forge.contract.authorization.MenuQueryService;
import io.github.luckybearbear.forge.platform.core.Result;
import io.github.luckybearbear.forge.platform.security.auth.ForgeAuthentication;
import io.github.luckybearbear.forge.service.identity.app.AdminLoginRequest;
import io.github.luckybearbear.forge.service.identity.app.AuthService;
import io.github.luckybearbear.forge.service.identity.app.LoginResponse;
import io.github.luckybearbear.forge.service.identity.app.MeResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端认证接口（双端前缀自动前插 /admin-api）：/admin-api/auth/login、/admin-api/auth/logout、
 * /admin-api/auth/me、/admin-api/auth/password（自助改密）、/admin-api/auth/menus（可见菜单树）。
 *
 * <p><b>双身份语义（tenant-admin-console-identity spec §3.2）</b>：登录请求体可选
 * {@code tenantCode}——空=平台管理员路径（PLATFORM token，grant.tenantId=null）；非空=租户用户
 * 走 appLogin 全语义（MEMBER token，带 tenantId 与业务 authorities）。类<b>不挂</b>类级注解：
 * 方法安全 override 语义（spring-security 7 单注解解析——方法级 {@code @PreAuthorize} <b>覆盖</b>
 * 类级，非 AND）下类级+方法级双声明会静默把类级守卫替换成方法级宽表达式，demo 架构钉子测试
 * （AdminControllerAuthorityPinTest）把双声明直接判红。各端点守卫显式声明：
 * {@code /login} 无注解（permitAll 默认项放行，钉子豁免白名单 EXEMPT 单条）；其余四端点挂
 * {@code @PreAuthorize("isAuthenticated()")}——匿名 401，PLATFORM 与 MEMBER token 均可达（双身份）。
 * 控制器薄层约定同 {@code AuthAppController}。
 *
 * <p><b>/menus 为 app 面同实现的 admin 镜像（Task 2 review Important-1）</b>：语义与
 * {@code AuthAppController#menus} 逐句一致（token 快照 authorities 直取 → 契约
 * {@link MenuQueryService}，不经 UserPermissionsQuery 重查）——管理台动态路由数据源走
 * /admin-api 前缀（vite dev 代理只转发 /admin-api），菜单可见性对 PLATFORM 超级全通过、
 * 对 MEMBER 按 authorities 过滤（spec 裁定零改动）。契约经 {@link ObjectProvider} 注入，
 * 未装配 service-authorization 时缺省空菜单列表。
 */
@RestController
@RequestMapping("/auth")
public class AuthAdminController {

    private static final String BEARER_PREFIX = "Bearer ";

    private final AuthService authService;
    private final ObjectProvider<MenuQueryService> menuQueryServiceProvider;

    public AuthAdminController(AuthService authService,
            ObjectProvider<MenuQueryService> menuQueryServiceProvider) {
        this.authService = authService;
        this.menuQueryServiceProvider = menuQueryServiceProvider;
    }

    /** 登录（唯一匿名端点——permitAll 默认项 {@code /admin-api/auth/login} 放行，钉子 EXEMPT 单条）。 */
    @PostMapping("/login")
    public Result<LoginResponse> login(@Valid @RequestBody AdminLoginRequest request) {
        return Result.ok(authService.adminLogin(request));
    }

    /** 登出（需已认证）：吊销请求 token。 */
    @PreAuthorize("isAuthenticated()")
    @PostMapping("/logout")
    public Result<Void> logout(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        authService.logout(bearerToken(authorization));
        return Result.ok();
    }

    /** 当前主体（需已认证，双身份）：PLATFORM/MEMBER 形态见 {@link MeResponse}。 */
    @PreAuthorize("isAuthenticated()")
    @GetMapping("/me")
    public Result<MeResponse> me() {
        return Result.ok(authService.currentUser());
    }

    /** 可见菜单树（需已认证，双身份）：token 快照 authorities 直取（语义见类 javadoc）；契约缺省/非 Forge 主体 → 空列表。 */
    @PreAuthorize("isAuthenticated()")
    @GetMapping("/menus")
    public Result<List<MenuNodeDTO>> menus() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof ForgeAuthentication forge)) {
            // 不可达防线（/admin-api/** 面经认证后到达）；与契约缺省同形
            return Result.ok(List.of());
        }
        MenuQueryService menuQueryService = menuQueryServiceProvider.getIfAvailable();
        if (menuQueryService == null) {
            return Result.ok(List.of()); // 契约未装配（identity 独立运行）缺省空菜单
        }
        Set<String> authorities = forge.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toUnmodifiableSet());
        return Result.ok(menuQueryService.visibleMenus(authorities));
    }

    /**
     * 自助改密（需已认证，双身份——按 token userType 分流）：旧密码错 IDENT-0401、新密码弱
     * IDENT-0400；成功后发布 UserPasswordChanged → 该用户全部既有 token（含本请求所用）吊销——
     * 响应 200 后需重新登录。
     */
    @PreAuthorize("isAuthenticated()")
    @PutMapping("/password")
    public Result<Void> changePassword(@Valid @RequestBody ChangeAdminPasswordRequest request) {
        authService.changeAdminPassword(request.oldPassword(), request.newPassword());
        return Result.ok();
    }

    private static String bearerToken(String authorization) {
        if (authorization != null
                && authorization.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return authorization.substring(BEARER_PREFIX.length());
        }
        return null;
    }
}
