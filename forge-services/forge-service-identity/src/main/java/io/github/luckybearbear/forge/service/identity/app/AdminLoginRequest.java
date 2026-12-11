package io.github.luckybearbear.forge.service.identity.app;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * admin 端登录请求（双身份，tenant-admin-console-identity Task 2）：平台管理员（全局账号）或
 * 租户用户（带租户编码）。
 *
 * <p>{@code tenantCode} 可空、无校验注解：<b>空/空白=平台路径</b>（{@code AuthService#adminLogin}
 * 现平台语义，PLATFORM token）；非空白=租户登录全语义（等价 {@code appLogin}——租户校验、恒时
 * 比较、权限集装配，MEMBER token）。表单是否携带该键由前端决定（spec §3.6）。
 */
public record AdminLoginRequest(
        @NotBlank @Size(max = 64) String username,
        @NotBlank String password,
        String tenantCode) {}
