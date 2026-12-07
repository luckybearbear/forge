package io.github.luckybearbear.forge.starter.storage;

import io.github.luckybearbear.forge.platform.storage.StorageClient;
import java.net.URI;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.BucketAlreadyOwnedByYouException;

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
            case S3:
                return s3StorageClient(properties.getS3());
            default:
                throw new IllegalStateException("未知的 forge.storage.type: " + properties.getType());
        }
    }

    /**
     * type=s3：endpointOverride + 静态凭证构建 {@link S3Client}（region 对 S3 兼容端点仅
     * 参与签名，任选 US_EAST_1）；path-style 开关——MinIO 必须 true（默认），阿里 OSS/
     * 腾讯 COS 等云端点要求 virtual-host style 设 false；ensure-bucket=true（默认）时启动即
     * {@code createBucket}，BucketAlreadyOwnedByYou 视为幂等成功吞掉。
     */
    private StorageClient s3StorageClient(StorageProperties.S3 s3) {
        if (s3.getEndpoint() == null || s3.getEndpoint().isBlank()
                || s3.getBucket() == null || s3.getBucket().isBlank()) {
            throw new IllegalStateException(
                    "forge.storage.type=s3 需要配置 forge.storage.s3.endpoint 与 forge.storage.s3.bucket");
        }
        if (s3.getAccessKey() == null || s3.getAccessKey().isBlank()
                || s3.getSecretKey() == null || s3.getSecretKey().isBlank()) {
            throw new IllegalStateException(
                    "forge.storage.type=s3 需要配置 forge.storage.s3.access-key 与 forge.storage.s3.secret-key");
        }
        S3Client client = S3Client.builder()
                .endpointOverride(URI.create(s3.getEndpoint()))
                .region(Region.US_EAST_1)
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(s3.getAccessKey(), s3.getSecretKey())))
                .forcePathStyle(s3.isPathStyle())
                .build();
        if (s3.isEnsureBucket()) {
            try {
                client.createBucket(b -> b.bucket(s3.getBucket()));
            } catch (BucketAlreadyOwnedByYouException e) {
                // bucket 已由本账号持有——幂等成功，静默吞掉
            }
        }
        return new S3StorageClient(client, s3.getBucket());
    }
}
