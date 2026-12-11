package io.github.luckybearbear.forge.demo;

import io.github.luckybearbear.forge.service.authorization.controller.admin.PermissionAdminController;
import io.github.luckybearbear.forge.service.identity.controller.admin.AuthAdminController;
import io.github.luckybearbear.forge.service.tenant.controller.admin.TenantAdminController;
import io.github.luckybearbear.forge.service.tenant.controller.admin.TenantPackageAdminController;
import io.github.luckybearbear.forge.starter.security.ForgeSecurityProperties;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.ClassUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 架构钉子（tenant-admin-console-identity spec §3.3——安全锚，防漏机制）：demo 全装配
 * classpath 是全部服务同台的唯一处，扫 {@code io.github.luckybearbear.forge} 下全部
 * {@code **.controller.admin} 包的 {@code @RestController} 类，逐类断言三条：
 *
 * <ol>
 *   <li><b>守卫在场</b>：类级或每个端点方法（{@code @RequestMapping} 系注解的 public 方法）带
 *       {@code @PreAuthorize}（任意表达式，含 {@code isAuthenticated()}）；豁免白名单仅
 *       {@code AuthAdminController.login} 一条（匿名登录端点，permitAll 放行）——
 *       admin-api 链门槛放宽为 authenticated 后，平台面收敛由控制器显式注解承担，
 *       新平台控制器漏挂注解即本测试红；</li>
 *   <li><b>禁双声明</b>：类级与方法级 {@code @PreAuthorize} 并存即失败——方法安全 override
 *       语义（spring-security 7 单注解解析，方法优先、类级仅回退，<b>非 AND</b>），双声明者
 *       大概率误以为在收窄、实为把类级守卫（如 PLATFORM）<b>替换</b>成宽表达式；</li>
 *   <li><b>豁免交叉核对</b>：豁免条目的路径必须出现在 {@link ForgeSecurityProperties} 的
 *       permitAll 默认清单匹配的 {@code /admin-api} 前缀路径中——防豁免漂移（豁免端点若不再
 *       被 permitAll 放行，匿名登录将 401）。</li>
 * </ol>
 *
 * <p>metadata 级扫描（{@link ClassPathScanningCandidateComponentProvider}，不实例化任何
 * 控制器）；类名去重（同一类经 reactor target/classes 与依赖 jar 双路径可能重复命中）。
 */
class AdminControllerAuthorityPinTest {

    /** 扫描基包：全部 forge 模块根。 */
    private static final String BASE_PACKAGE = "io.github.luckybearbear.forge";

    /** 双端前缀（controller.admin 包名映射，平台侧单源 ForgeApiPrefixProperties）。 */
    private static final String ADMIN_API_PREFIX = "/admin-api";

    /**
     * 豁免白名单（spec §3.3，钉死在常量清单防漂移）：仅 {@code AuthAdminController.login}
     * 一条——匿名登录端点（permitAll 默认项放行）。新增豁免须同时过第 3 条断言。
     */
    private static final List<Exemption> EXEMPT =
            List.of(new Exemption(AuthAdminController.class, "login"));

    /** 豁免条目：控制器类 + 端点方法名。 */
    private record Exemption(Class<?> controller, String method) {
    }

    /** 钉子覆盖面实证（防扫描路径漂移致断言空转）：四个存量平台控制器必须全部被扫到。 */
    private static final List<Class<?>> KNOWN_ADMIN_CONTROLLERS = List.of(TenantAdminController.class,
            TenantPackageAdminController.class, PermissionAdminController.class, AuthAdminController.class);

    /** 断言①+②：守卫在场、禁双声明。 */
    @Test
    void everyAdminControllerCarriesPreAuthorizeGuard() {
        List<Class<?>> controllers = scanAdminControllers();
        assertThat(controllers).isNotEmpty();
        assertThat(controllers).containsAll(KNOWN_ADMIN_CONTROLLERS);

        List<String> violations = new ArrayList<>();
        for (Class<?> controller : controllers) {
            boolean classLevel = hasPreAuthorize(controller);
            for (Method method : endpointMethods(controller)) {
                boolean methodLevel = hasPreAuthorize(method);
                if (classLevel && methodLevel) {
                    // 断言②：override 语义下方法级注解覆盖类级（非 AND）——双声明会把类级
                    // 守卫静默替换成方法级宽表达式，逼显式意图（删类级或删方法级）
                    violations.add(controller.getSimpleName() + "#" + method.getName()
                            + "：类级与方法级 @PreAuthorize 双声明——方法级覆盖类级（非 AND），"
                            + "类级守卫被替换；请删除其一，显式声明意图");
                }
                if (!classLevel && !methodLevel && !exempt(controller, method)) {
                    violations.add(controller.getSimpleName() + "#" + method.getName()
                            + "：admin 控制器类或端点方法须带 @PreAuthorize（链门槛已放宽为"
                            + " authenticated，平台面收敛由显式注解承担）；确属匿名豁免须登记 EXEMPT");
                }
            }
        }
        assertThat(violations).as("admin 控制器守卫钉子违例：%s", violations).isEmpty();
    }

    /** 断言③：豁免路径与 permitAll 默认清单交叉核对（防豁免漂移）。 */
    @Test
    void exemptPathsAreCoveredByPermitAllDefaults() {
        assertThat(EXEMPT).as("豁免白名单预期单条（spec §3.3）").hasSize(1);
        List<String> permitAll = permitAllDefaults();
        for (Exemption exemption : EXEMPT) {
            String adminApiPath = ADMIN_API_PREFIX + classMapping(exemption.controller())
                    + methodMapping(method(exemption));
            assertThat(permitAll).as("豁免端点 %s 须在 forge.security.permit-all 默认清单内"
                            + "（否则匿名登录 401）", adminApiPath)
                    .contains(adminApiPath);
        }
    }

    // ---------------------------------------------------------------- 扫描与反射

    /**
     * 评审 I-2 回归锚：端点枚举必须覆盖继承端点（Spring MVC 会在子类 handler 上注册继承的
     * public 映射方法）。探针类非 {@code @RestController} 且栖身本测试包（不含
     * {@code .controller.admin}）——不进扫描集，不污染钉子主体。
     */
    @Test
    void endpointEnumerationCoversInheritedEndpoints() {
        assertThat(endpointMethods(InheritedEndpointChild.class))
                .extracting(Method::getName)
                .containsExactly("inheritedEndpoint");
    }

    /** 探针基类：带一个端点方法，仅由子类继承触达。 */
    static class InheritedEndpointBase {
        @SuppressWarnings("unused")
        @GetMapping("/inherited")
        public String inheritedEndpoint() {
            return "inherited";
        }
    }

    /** 探针子类：自身零声明端点——枚举不到继承方法即锚红。 */
    static class InheritedEndpointChild extends InheritedEndpointBase {
    }

    private static List<Class<?>> scanAdminControllers() {
        ClassPathScanningCandidateComponentProvider provider =
                new ClassPathScanningCandidateComponentProvider(false);
        provider.setEnvironment(new StandardEnvironment());
        provider.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        Set<Class<?>> classes = new LinkedHashSet<>();
        for (BeanDefinition candidate : provider.findCandidateComponents(BASE_PACKAGE)) {
            String className = candidate.getBeanClassName();
            // 与 ForgeApiPrefixRequestMappingHandlerMapping 同一规范化判断（padded 后完整段
            // .controller.admin.——评审 Minor 3 吸收：contains 半段匹配略宽于路由判定）
            if (!("." + ClassUtils.getPackageName(className) + ".").contains(".controller.admin.")) {
                continue;
            }
            classes.add(load(className));
        }
        return List.copyOf(classes);
    }

    private static Class<?> load(String className) {
        try {
            return ClassUtils.forName(className, AdminControllerAuthorityPinTest.class.getClassLoader());
        } catch (ClassNotFoundException | LinkageError ex) {
            throw new IllegalStateException("钉子扫描无法加载控制器类 " + className, ex);
        }
    }

    /**
     * 端点方法：public 且带 {@code @RequestMapping} 系注解（GetMapping/PostMapping 等 meta 携带）。
     * {@code getMethods()} 含父类/接口继承的 public 方法——Spring MVC 会在子类 handler 上注册
     * 继承端点，钉子必须一并核查（评审 I-2 修正：getDeclaredMethods 漏检继承端点）；
     * getMethods 无重复（同名同签名取最具体声明），bridge/synthetic 排除防误报。
     */
    private static List<Method> endpointMethods(Class<?> controller) {
        return Arrays.stream(controller.getMethods())
                .filter(method -> !method.isBridge() && !method.isSynthetic())
                .filter(method -> AnnotatedElementUtils.hasAnnotation(method, RequestMapping.class))
                .toList();
    }

    private static boolean hasPreAuthorizeAnnotated(java.lang.reflect.AnnotatedElement element) {
        return AnnotatedElementUtils.findMergedAnnotation(element, PreAuthorize.class) != null;
    }

    private static boolean hasPreAuthorize(Class<?> controller) {
        return hasPreAuthorizeAnnotated(controller);
    }

    private static boolean hasPreAuthorize(Method method) {
        return hasPreAuthorizeAnnotated(method);
    }

    private static boolean exempt(Class<?> controller, Method method) {
        return EXEMPT.stream()
                .anyMatch(exemption -> exemption.controller() == controller
                        && exemption.method().equals(method.getName()));
    }

    private static Method method(Exemption exemption) {
        return Arrays.stream(exemption.controller().getDeclaredMethods())
                .filter(candidate -> candidate.getName().equals(exemption.method()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "豁免条目方法不存在：" + exemption));
    }

    private static String classMapping(Class<?> controller) {
        RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
        assertThat(mapping).as("豁免控制器 %s 须有 @RequestMapping 类级路径", controller.getSimpleName())
                .isNotNull();
        return firstPath(mapping);
    }

    private static String methodMapping(Method method) {
        RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
        assertThat(mapping).as("豁免方法 %s#%s 须有 @RequestMapping 系端点路径",
                method.getDeclaringClass().getSimpleName(), method.getName()).isNotNull();
        return firstPath(mapping);
    }

    private static String firstPath(RequestMapping mapping) {
        String[] paths = mapping.path().length > 0 ? mapping.path() : mapping.value();
        assertThat(paths).as("@RequestMapping 须声明显式路径").isNotEmpty();
        return paths[0];
    }

    /**
     * permitAll 默认清单：直接读 {@link ForgeSecurityProperties} permitAll 组件上的
     * {@code @DefaultValue} 注解——链零配置装配时消费的正是同一份注解值（单源，无漂移面）。
     * 不走 Binder：Boot 4 空属性源下 record 构造器绑定不触发（BindResult 未绑定），
     * 垫哑属性亦不生效，内部行为不依赖。
     */
    private static List<String> permitAllDefaults() {
        RecordComponent[] components = ForgeSecurityProperties.class.getRecordComponents();
        RecordComponent component = Arrays.stream(components)
                .filter(recordComponent -> "permitAll".equals(recordComponent.getName()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "ForgeSecurityProperties 缺 permitAll 组件（默认清单单源被挪动）"));
        // @DefaultValue 的 @Target 不含 METHOD：record 组件注解按 target 传播——组件本位或
        // 规范构造器参数（PARAMETER）两处择一可读（组件 index 与规范构造器参数 index 一一对应）
        DefaultValue defaultValue = component.getAnnotation(DefaultValue.class);
        if (defaultValue == null) {
            defaultValue = Arrays.stream(ForgeSecurityProperties.class.getDeclaredConstructors())
                    .filter(constructor -> constructor.getParameterCount() == components.length)
                    .map(constructor -> constructor.getParameters()[Arrays.asList(components)
                            .indexOf(component)].getAnnotation(DefaultValue.class))
                    .filter(java.util.Objects::nonNull)
                    .findFirst()
                    .orElse(null);
        }
        assertThat(defaultValue).as("permitAll 组件须带 @DefaultValue（默认清单单源）").isNotNull();
        return List.of(defaultValue.value());
    }
}
