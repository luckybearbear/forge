package io.github.luckybearbear.forge.demo.mold.domain;

import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** 模具仓库：所有读写经 Hibernate 判别式多租户自动按当前租户过滤（spec §6.1）。 */
public interface MoldRepository extends JpaRepository<MoldJpaEntity, String> {

    /**
     * 按业务键批量查存量（Task 16 导入 UPSERT）：loadExisting 前置查询与 saveBatch 批内重查共用；
     * 租户/软删除过滤由判别式与 @SoftDelete 查询改写自动附加。
     */
    List<MoldJpaEntity> findByMoldNumberIn(Collection<String> moldNumbers);

    /**
     * 按 moldNumber 稳定定序分页（导出 offset 分页的确定性保证——PG 无 ORDER BY 的分页顺序未定义）；
     * 次级键 {@code id asc} 消除 NULL 键行（register API 产生、回填不覆盖）的并列不定序
     * （并列 NULL 行超一页时 offset 分页可能丢/重行，终审裁量②）。
     * 计数由 Spring Data 从 JPQL 派生。
     */
    @Query("select m from MoldJpaEntity m order by m.moldNumber asc, m.id asc")
    Page<MoldJpaEntity> pageBy(Pageable pageable);

    /**
     * admin 分页列表（exchange-web-components 冻结计划 Task 2）：keyword 可空——null/blank 由
     * 调用方归一为 null 后不过滤；命中列 {@code moldNumber}/{@code name} 均不分大小写 contains；
     * 定序沿用 {@code moldNumber asc, m.id asc}（同上：PG 无 ORDER BY 的分页顺序未定义）。
     * 租户/软删除过滤由判别式与 @SoftDelete 查询改写自动附加；计数由 Spring Data 派生。
     *
     * <p><b>偏差记录（冻结原文技术不可执行）</b>：冻结原文 {@code :keyword is null} 裸参在
     * PG + Hibernate 7 下报 {@code function lower(bytea) does not exist}——同一参数既用于
     * {@code is null} 又用于 {@code ||} 拼接时，PG 对未类型化参数推断为 bytea；两处用法显式
     * {@code cast(... as String)} 后语义不变（集成测试实证），方法签名与 Interface 契约不动。
     */
    @Query("select m from MoldJpaEntity m"
            + " where (cast(:keyword as String) is null"
            + " or lower(m.moldNumber) like lower(concat('%', cast(:keyword as String), '%'))"
            + " or lower(m.name) like lower(concat('%', cast(:keyword as String), '%')))"
            + " order by m.moldNumber asc, m.id asc")
    Page<MoldJpaEntity> pageBy(String keyword, Pageable pageable);
}
