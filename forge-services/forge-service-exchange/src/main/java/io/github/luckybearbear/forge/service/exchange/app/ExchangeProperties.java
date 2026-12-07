package io.github.luckybearbear.forge.service.exchange.app;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * forge.exchange.* 属性（spec §5.3 引入引出限额）：文件大小上限（默认 20 MiB）、单次任务行数上限
 * （10 万）、解析读块行数（500）、并发任务上限（4）、文件保留期天数（7）。
 *
 * <p>属性类范式照 starter/storage 的 {@code StorageProperties}（类 + getter/setter，无 Lombok）；
 * 经 {@code ExchangeServiceAutoConfiguration} 的 {@code @EnableConfigurationProperties} 注册。
 */
@ConfigurationProperties(prefix = "forge.exchange")
public class ExchangeProperties {

    /** 单文件大小上限（字节），默认 20971520 = 20 MiB；超限上传/导出即拒（EXCH-0415）。 */
    private long maxFileSizeBytes = 20 * 1024 * 1024;

    /** 单次任务行数上限（导入行数/导出行数），默认 100000。 */
    private long maxRows = 100_000;

    /** Excel 流式解析每块读取行数，默认 500。 */
    private int chunkSize = 500;

    /** 并发任务上限（虚拟线程执行器信号量许可数），默认 4。 */
    private int maxConcurrentTasks = 4;

    /** 引入引出文件保留期（天），过期由 RetentionCleaner 每日清理，默认 7。 */
    private int retentionDays = 7;

    public long getMaxFileSizeBytes() {
        return maxFileSizeBytes;
    }

    public void setMaxFileSizeBytes(long maxFileSizeBytes) {
        this.maxFileSizeBytes = maxFileSizeBytes;
    }

    public long getMaxRows() {
        return maxRows;
    }

    public void setMaxRows(long maxRows) {
        this.maxRows = maxRows;
    }

    public int getChunkSize() {
        return chunkSize;
    }

    public void setChunkSize(int chunkSize) {
        this.chunkSize = chunkSize;
    }

    public int getMaxConcurrentTasks() {
        return maxConcurrentTasks;
    }

    public void setMaxConcurrentTasks(int maxConcurrentTasks) {
        this.maxConcurrentTasks = maxConcurrentTasks;
    }

    public int getRetentionDays() {
        return retentionDays;
    }

    public void setRetentionDays(int retentionDays) {
        this.retentionDays = retentionDays;
    }
}
