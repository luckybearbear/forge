package io.github.luckybearbear.forge.service.exchange.app;

import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * 引入引出权限校验器（spec §5.3）：任务中心服务层"功能级 + 模型级"双查的统一入口——
 * {@code require("exchange:import", meta.authority())}。任一 code 不在当前认证 authorities 内
 * 即抛 {@link AccessDeniedException}("FORGE-0403")，由 security 链统一映射 403（服务层不
 * 重复造错误码）；未认证（无 Authentication）视同无任何权限。空参（无要求）恒放行。
 */
@Component
public class ExchangeAuthorityChecker {

    /** 全部 codes 均已授权方放行；缺失任一 → 403（FORGE-0403 语义）。 */
    public void require(String... codes) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        Set<String> granted = authentication == null ? Set.of()
                : authentication.getAuthorities().stream()
                        .map(GrantedAuthority::getAuthority)
                        .collect(Collectors.toUnmodifiableSet());
        for (String code : codes) {
            if (!granted.contains(code)) {
                throw new AccessDeniedException("FORGE-0403");
            }
        }
    }
}
