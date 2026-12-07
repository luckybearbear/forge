package io.github.luckybearbear.forge.demo.mold.exchange;

import io.github.luckybearbear.forge.contract.mold.MoldStatus;
import io.github.luckybearbear.forge.demo.mold.domain.MoldJpaEntity;
import io.github.luckybearbear.forge.demo.mold.domain.MoldRepository;
import io.github.luckybearbear.forge.platform.excel.ExchangeSheetMeta;
import io.github.luckybearbear.forge.platform.excel.WriteMode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Task 16 首接入单测（mock repository，照 MoldServiceTest 范式）：聚焦 ImportModel 的
 * UPSERT 自决合并（T14 协议——saveBatch 按本批键集重查自决插入/更新，不依赖 loadExisting
 * 调用时序）与 status 标签/值→枚举经 MoldStatusProvider 反查。
 * 端到端管线（解析→chunk→执行器）归 service-exchange 既有测试与 T17 冒烟。
 */
class MoldImportModelTest {

    private MoldRepository repository;
    private MoldImportModel model;

    @BeforeEach
    void setUp() {
        repository = mock(MoldRepository.class);
        model = new MoldImportModel(repository, new MoldStatusProvider());
    }

    private static MoldRow row(String moldNumber, String name, String specification, String status) {
        return new MoldRow(moldNumber, name, specification, status);
    }

    private static MoldJpaEntity existing(String id, String moldNumber) {
        var entity = new MoldJpaEntity(moldNumber, "旧名称", "旧规格", MoldStatus.IN_SERVICE);
        entity.setId(id);
        return entity;
    }

    @Test
    void metaDeclaresUpsertOnMoldNumberBusinessKey() {
        ExchangeSheetMeta meta = model.meta();
        assertThat(meta.key()).isEqualTo("mold");
        assertThat(meta.name()).isEqualTo("模具");
        assertThat(meta.rowType()).isEqualTo(MoldRow.class);
        assertThat(meta.writeMode()).isEqualTo(WriteMode.UPSERT);
        assertThat(meta.businessKey()).isEqualTo("moldNumber");
        assertThat(meta.authority()).isEqualTo("mold:import");
    }

    @Test
    void saveBatchInsertsNewRowsWhenBusinessKeyAbsent() {
        when(repository.findByMoldNumberIn(anyCollection())).thenReturn(List.of());

        model.saveBatch(List.of(
                row("M-001", "上盖板模具", "两腔", "IN_SERVICE"),
                row("M-002", "下盖板模具", "四腔", "RETIRED")));

        ArgumentCaptor<List<MoldJpaEntity>> captor = captor();
        verify(repository).saveAll(captor.capture());
        assertThat(captor.getValue())
                .hasSize(2)
                .satisfiesExactlyInAnyOrder(
                        entity -> {
                            assertThat(entity.getId()).isNull(); // 主键由 @PrePersist 赋值（mock 不触发）
                            assertThat(entity.getMoldNumber()).isEqualTo("M-001");
                            assertThat(entity.getName()).isEqualTo("上盖板模具");
                            assertThat(entity.getSpecification()).isEqualTo("两腔");
                            assertThat(entity.getStatus()).isEqualTo(MoldStatus.IN_SERVICE);
                        },
                        entity -> {
                            assertThat(entity.getMoldNumber()).isEqualTo("M-002");
                            assertThat(entity.getStatus()).isEqualTo(MoldStatus.RETIRED);
                        });
    }

    @Test
    void saveBatchUpdatesExistingRowsInPlaceAndInsertsNewOnes() {
        MoldJpaEntity existing = existing("m-1", "M-001");
        when(repository.findByMoldNumberIn(anyCollection())).thenReturn(List.of(existing));

        model.saveBatch(List.of(
                row("M-001", "新名称", "新规格", "退役"),
                row("M-002", "新模具", null, "在用")));

        ArgumentCaptor<List<MoldJpaEntity>> captor = captor();
        verify(repository).saveAll(captor.capture());
        assertThat(captor.getValue()).hasSize(2);
        // 存在 → 原实例原地更新（id 保留，供乐观锁增量更新而非重插）
        assertThat(captor.getValue()).contains(existing);
        assertThat(existing.getId()).isEqualTo("m-1");
        assertThat(existing.getName()).isEqualTo("新名称");
        assertThat(existing.getSpecification()).isEqualTo("新规格");
        assertThat(existing.getStatus()).isEqualTo(MoldStatus.RETIRED);
        // 新键 → 插入
        assertThat(captor.getValue()).anySatisfy(entity -> {
            assertThat(entity.getId()).isNull();
            assertThat(entity.getMoldNumber()).isEqualTo("M-002");
            assertThat(entity.getStatus()).isEqualTo(MoldStatus.IN_SERVICE);
        });
    }

    @Test
    void saveBatchConvertsStatusLabelToEnumViaProvider() {
        when(repository.findByMoldNumberIn(anyCollection())).thenReturn(List.of());

        model.saveBatch(List.of(
                row("M-001", "甲", null, "在用"),
                row("M-002", "乙", null, "维修中"),
                row("M-003", "丙", null, "退役")));

        ArgumentCaptor<List<MoldJpaEntity>> captor = captor();
        verify(repository).saveAll(captor.capture());
        assertThat(captor.getValue())
                .extracting(MoldJpaEntity::getStatus)
                .containsExactlyInAnyOrder(
                        MoldStatus.IN_SERVICE, MoldStatus.UNDER_MAINTENANCE, MoldStatus.RETIRED);
    }

    @Test
    void saveBatchDeduplicatesSameBusinessKeyWithinBatchLastWins() {
        when(repository.findByMoldNumberIn(anyCollection())).thenReturn(List.of());

        model.saveBatch(List.of(
                row("M-001", "先到", null, "在用"),
                row("M-001", "后到", null, "退役")));

        ArgumentCaptor<List<MoldJpaEntity>> captor = captor();
        verify(repository).saveAll(captor.capture());
        assertThat(captor.getValue()).hasSize(1); // 批内同键合并，否则违反 (tenant_id, mold_number) 唯一索引
        assertThat(captor.getValue().get(0).getName()).isEqualTo("后到");
        assertThat(captor.getValue().get(0).getStatus()).isEqualTo(MoldStatus.RETIRED);
    }

    @Test
    void saveBatchRejectsUnknownStatusBeforeTouchingRepository() {
        when(repository.findByMoldNumberIn(anyCollection())).thenReturn(List.of());

        assertThatThrownBy(() -> model.saveBatch(List.of(row("M-001", "甲", null, "报废"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("报废");
        verify(repository, never()).saveAll(any());
    }

    @Test
    void loadExistingMapsEntitiesToRowsKeyedByBusinessKey() {
        when(repository.findByMoldNumberIn(anyCollection())).thenReturn(List.of(existing("m-1", "M-001")));

        Map<String, MoldRow> existingRows = model.loadExisting(List.of("M-001", "M-x"));

        assertThat(existingRows).containsOnlyKeys("M-001");
        MoldRow row = existingRows.get("M-001");
        assertThat(row.getMoldNumber()).isEqualTo("M-001");
        assertThat(row.getName()).isEqualTo("旧名称");
        assertThat(row.getSpecification()).isEqualTo("旧规格");
        assertThat(row.getStatus()).isEqualTo("IN_SERVICE"); // 值形态（option value = 枚举名）
    }

    @Test
    void loadExistingReturnsEmptyMapForEmptyKeys() {
        assertThat(model.loadExisting(List.of())).isEmpty();
        verify(repository, never()).findByMoldNumberIn(anyCollection());
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<List<MoldJpaEntity>> captor() {
        return ArgumentCaptor.forClass((Class) List.class);
    }
}
