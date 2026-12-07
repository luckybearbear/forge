package io.github.luckybearbear.forge.service.exchange.app;

import io.github.luckybearbear.forge.contract.exchange.ExchangeErrorCodes;
import io.github.luckybearbear.forge.platform.core.BusinessException;
import io.github.luckybearbear.forge.platform.excel.ColumnOption;
import io.github.luckybearbear.forge.platform.excel.ColumnSelectProvider;
import io.github.luckybearbear.forge.platform.excel.ExchangeColumn;
import io.github.luckybearbear.forge.platform.excel.ExchangeSheet;
import io.github.luckybearbear.forge.platform.excel.ExchangeSheetMeta;
import io.github.luckybearbear.forge.platform.excel.WriteMode;
import io.github.luckybearbear.forge.service.exchange.spi.ExportModel;
import io.github.luckybearbear.forge.service.exchange.spi.ExchangeModels;
import io.github.luckybearbear.forge.service.exchange.spi.ImportModel;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * 模型注册表 + 权限校验器单测（计划 934-981 测试模板为基，两处对实际 API 的适配：
 * BusinessException 取值方法为 {@code errorCode()}（模板误写 getErrorCode）；
 * 补充重复 key/列表/提供者发现/未认证分支）。行 POJO 须 public（T4 裁定：fesod
 * newInstance 反射）。
 */
class ExchangeModelRegistryTest {

    @ExchangeSheet(key = "m", name = "M")
    public record MRow(String code) {}

    /** providersOf 反射发现用行类型：仅 status 列声明下拉提供者 "st"。 */
    static class RRow {
        @ExchangeColumn(optionsProvider = "st")
        String status;
    }

    static class StProvider implements ColumnSelectProvider {
        @Override public String getName() { return "st"; }
        @Override public List<ColumnOption> getOptions() { return List.of(); }
    }

    static class OtherProvider implements ColumnSelectProvider {
        @Override public String getName() { return "other"; }
        @Override public List<ColumnOption> getOptions() { return List.of(); }
    }

    static class MImport implements ImportModel<MRow> {
        @Override public ExchangeSheetMeta meta() {
            return new ExchangeSheetMeta("m", "M", MRow.class, WriteMode.UPSERT, "code", "m:import");
        }
        @Override public Map<String, MRow> loadExisting(Collection<String> keys) { return Map.of(); }
        @Override public void saveBatch(List<MRow> rows) {}
    }

    /** 与 MImport 同 key：导入/导出为独立命名空间，同 key 双侧注册是预期形态（T16 mold 即如此）。 */
    static class MExport implements ExportModel<MRow> {
        @Override public ExchangeSheetMeta meta() {
            return new ExchangeSheetMeta("m", "M", MRow.class, WriteMode.UPSERT, "code", "m:export");
        }
        @Override public List<MRow> fetchPage(long offset, int limit) { return List.of(); }
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void resolvesRegisteredModels_andThrowsForUnknownKey() {
        var registry = new ExchangeModelRegistry(List.of(new MImport()), List.of(new MExport()));
        assertThat(registry.importModel("m")).isInstanceOf(MImport.class);
        assertThat(registry.exportModel("m")).isInstanceOf(MExport.class);
        assertThatThrownBy(() -> registry.importModel("nope"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).errorCode().code())
                .isEqualTo(ExchangeErrorCodes.EXCH_MODEL_NOT_FOUND.code());
        assertThatThrownBy(() -> registry.exportModel("nope"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).errorCode().code())
                .isEqualTo(ExchangeErrorCodes.EXCH_MODEL_NOT_FOUND.code());
    }

    @Test
    void duplicateModelKeyWithinSameSideRejected() {
        assertThatThrownBy(() -> new ExchangeModelRegistry(
                List.of(new MImport(), new MImport()), List.of()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new ExchangeModelRegistry(
                List.of(), List.of(new MExport(), new MExport())))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void listsModelsOrderedByKeyThenType() {
        var registry = new ExchangeModelRegistry(List.of(new MImport()), List.of(new MExport()));
        assertThat(registry.list())
                .extracting(ExchangeModelRegistry.ModelSummary::key,
                        ExchangeModelRegistry.ModelSummary::name,
                        ExchangeModelRegistry.ModelSummary::type)
                .containsExactly(tuple("m", "M", "IMPORT"), tuple("m", "M", "EXPORT"));
    }

    @Test
    void providersOfReturnsReferencedBeansOnly() {
        var registry = new ExchangeModelRegistry(List.of(new MImport()), List.of(),
                List.of(new StProvider(), new OtherProvider()));
        assertThat(registry.providersOf(RRow.class))
                .extracting(ColumnSelectProvider::getName)
                .containsExactly("st");
        assertThat(registry.providersOf(MRow.class)).isEmpty();
    }

    @Test
    void exchangeModelsIndexesProvidersByName() {
        assertThat(ExchangeModels.providers(List.of(new StProvider(), new OtherProvider())))
                .containsOnlyKeys("st", "other");
        assertThatThrownBy(() -> ExchangeModels.providers(
                List.of(new StProvider(), new StProvider())))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void authorityCheckerPassesAndDenies() {
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("u", "n", "m:import"));
        new ExchangeAuthorityChecker().require("m:import");
        new ExchangeAuthorityChecker().require();
        assertThatThrownBy(() -> new ExchangeAuthorityChecker().require("m:export"))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> new ExchangeAuthorityChecker().require("m:import", "m:export"))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void authorityCheckerDeniesWhenUnauthenticated() {
        SecurityContextHolder.clearContext();
        assertThatThrownBy(() -> new ExchangeAuthorityChecker().require("m:import"))
                .isInstanceOf(AccessDeniedException.class);
    }
}
