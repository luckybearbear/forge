package io.github.luckybearbear.forge.service.exchange.app;

import java.time.Duration;
import java.time.Instant;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 保留期清理任务（spec §5.3）：每日 03:30 委托 {@link ExchangeFileService#cleanupExpired} 清理
 * 创建超过 forge.exchange.retention-days 的引入引出文件。
 *
 * <p>方法体仅委托（cutoff = now - retentionDays），便于测试直调；@Scheduled 生效依赖 T8 job-starter
 * 的 @EnableScheduling 恒开基线（本模块测试不起容器）。单实例直跑，多实例并发去重（ShedLock）为
 * 演进项。清理本身跨租户全量（仓储 native SQL 评审逃生口），无须租户上下文。
 */
@Component
public class RetentionCleaner {

    private final ExchangeFileService fileService;
    private final ExchangeProperties properties;

    public RetentionCleaner(ExchangeFileService fileService, ExchangeProperties properties) {
        this.fileService = fileService;
        this.properties = properties;
    }

    /** 每日 03:30 触发；返回值仅为直调可断言（调度侧忽略）。 */
    @Scheduled(cron = "0 30 3 * * *")
    public int cleanExpired() {
        return fileService.cleanupExpired(
                Instant.now().minus(Duration.ofDays(properties.getRetentionDays())));
    }
}
