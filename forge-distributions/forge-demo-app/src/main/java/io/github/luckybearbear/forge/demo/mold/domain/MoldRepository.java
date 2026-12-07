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
}
