package io.github.luckybearbear.forge.starter.storage;

import io.github.luckybearbear.forge.platform.storage.StorageClient;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * 存储装配：按 {@code forge.storage.type} 选择实现（默认 local）。
 * {@code @ConditionalOnMissingBean(StorageClient.class)}——应用自定义任意 StorageClient
 * 时本装配整体让位。
 */
@AutoConfiguration
@EnableConfigurationProperties(StorageProperties.class)
public class ForgeStorageAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(StorageClient.class)
    StorageClient storageClient(StorageProperties properties) {
        switch (properties.getType()) {
            case LOCAL:
                return new LocalStorageClient(properties.getLocal().getBaseDir());
            case MINIO:
                // TODO Task 7: type=minio 分支——基于 StorageProperties.Minio（endpoint/access-key/
                //  secret-key/bucket/ensure-bucket）装配 S3 兼容 StorageClient 实现，与 local 分支同处本配置类。
                throw new IllegalStateException("forge.storage.type=minio 尚未装配（Task 7 提供 MinIO 实现）");
            default:
                throw new IllegalStateException("未知的 forge.storage.type: " + properties.getType());
        }
    }
}
