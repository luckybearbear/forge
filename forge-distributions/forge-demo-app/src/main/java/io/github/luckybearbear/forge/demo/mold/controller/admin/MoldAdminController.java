package io.github.luckybearbear.forge.demo.mold.controller.admin;

import io.github.luckybearbear.forge.demo.mold.app.MoldService;
import io.github.luckybearbear.forge.demo.mold.domain.MoldJpaEntity;
import io.github.luckybearbear.forge.platform.core.Result;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * admin 端模具分页列表（exchange-web-components 冻结计划 Task 2，tenant-admin-console-identity
 * Task 7）：包名含 {@code .controller.admin.} → platform-web 双端前缀映射自动前插 /admin-api
 * （spec §6.5），实际路径 /admin-api/molds。
 *
 * <p><b>方法级 @PreAuthorize（单端点，阶段一钉子 AdminControllerAuthorityPinTest 断言②：禁类级+
 * 方法级双声明——方法安全 override 语义下双声明会静默替换类级守卫）</b>：权限点 {@code mold:list}
 * （冻结 Task 2 提交信息口径；字典 seed 迁移在冻结 Task 3 落地，测试夹具自建——T15 Ruling）。
 * 方法安全由 forge-security-starter 的 @EnableMethodSecurity 激活；无权限 → 403 FORGE-0403
 * 统一体（已认证越权）。
 */
@RestController
@RequestMapping("/molds")
public class MoldAdminController {

    private final MoldService moldService;

    public MoldAdminController(MoldService moldService) {
        this.moldService = moldService;
    }

    /**
     * keyword 可空（null/blank 不过滤，moldNumber/name 不分大小写 contains）；page/size 缺省
     * 0/20。返回 {@code Result<List<MoldView>>}（冻结 Interface 原文：分页 content 列表形态）。
     */
    @GetMapping
    @PreAuthorize("hasAuthority('mold:list')")
    public Result<List<MoldView>> list(@RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return Result.ok(moldService.page(keyword, PageRequest.of(page, size)).getContent()
                .stream().map(MoldAdminController::toView).toList());
    }

    private static MoldView toView(MoldJpaEntity entity) {
        return new MoldView(entity.getId(), entity.getMoldNumber(), entity.getName(),
                entity.getSpecification(), entity.getStatus().name());
    }
}
