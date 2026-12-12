package io.github.luckybearbear.forge.service.identity.app;

import java.util.Set;

/**
 * /me 响应：当前认证主体快照（SecurityContext 的 ForgeAuthentication）——
 * app 端含 tenantId/权限集；admin 端双身份：PLATFORM 形态 tenantId=null、权限集为
 * PLATFORM 常量授权，MEMBER 形态带 tenantId 与业务权限集。{@code username} 为显示名查表回填
 * （PLATFORM→platform_admin.username、MEMBER→identity user.username 判别式下命中本租户行；
 * 主体不存在时 null——防御，spec §3.5）：前端 Layout 显示名消费，加字段向后兼容。
 */
public record MeResponse(String userId, String tenantId, String userType, Set<String> authorities,
                         String username) {}
