package io.github.luckybearbear.forge.starter.storage;

import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import java.io.ByteArrayInputStream;
import java.net.URI;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 真实 RustFS 容器（Apache2.0 的 MinIO 替代，S3 兼容、同 9000 端口/path-style 部署模型）
 * 上的往返集成测试（store→exists→read→delete→exists）。无 Docker 环境整体跳过
 * （disabledWithoutDocker），此时由 {@link S3StorageClientTest} 的纯单测兜底 key 生成/
 * 后缀剥离逻辑。测试对象是 S3 协议行为而非特定厂商——对 MinIO/云 OSS 端点同理成立。
 *
 * <p>与 brief 代码的出入（AWS SDK 2.31.35 jar 实证）：{@code credentialsProvider}
 * 只接受 {@code AwsCredentialsProvider}/{@code IdentityProvider}，而
 * {@code AwsBasicCredentials} 是身份非 provider，故须以
 * {@code StaticCredentialsProvider.create(...)} 包装。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
class S3StorageClientIntegrationTest {

    @Container
    static final GenericContainer<?> RUSTFS = new GenericContainer<>("rustfs/rustfs:1.0.7")
            .withCommand("server /data")
            .withEnv("RUSTFS_ACCESS_KEY", "forge").withEnv("RUSTFS_SECRET_KEY", "forge123456")
            .withExposedPorts(9000);

    private S3Client client() {
        return S3Client.builder()
                .endpointOverride(URI.create("http://" + RUSTFS.getHost() + ":" + RUSTFS.getMappedPort(9000)))
                .region(Region.US_EAST_1)
                .credentialsProvider(
                        software.amazon.awssdk.auth.credentials.StaticCredentialsProvider.create(
                                software.amazon.awssdk.auth.credentials.AwsBasicCredentials.create("forge", "forge123456")))
                .forcePathStyle(true) // RustFS/MinIO 必须 path-style
                .build();
    }

    @Test
    void roundtripAgainstRealRustfs() throws Exception {
        var s3 = client();
        var bucket = "forge-test";
        s3.createBucket(b -> b.bucket(bucket)); // 容器每轮新建，bucket 必不存在（幂等吞掉仅装配路径需要）
        var storage = new S3StorageClient(s3, bucket);
        var key = storage.store(new ByteArrayInputStream("hello".getBytes()), "a.xlsx", "application/octet-stream");
        assertThat(storage.exists(key)).isTrue();
        try (var in = storage.read(key)) {
            assertThat(new String(in.readAllBytes())).isEqualTo("hello");
        }
        storage.delete(key);
        assertThat(storage.exists(key)).isFalse();
    }
}
