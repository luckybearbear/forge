package io.github.luckybearbear.forge.starter.storage;

import java.nio.file.Path;
import java.nio.file.Paths;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * forge.storage.* 属性：{@code forge.storage.type} 选定实现（local|minio，默认 local），
 * 其余为各实现的连接参数。minio 各项在 type=local 时闲置（Task 7 装配 MinIO 实现时生效）。
 */
@ConfigurationProperties(prefix = "forge.storage")
public class StorageProperties {

    /** 存储实现类型：local（本地文件系统，默认）| minio（S3 兼容对象存储）。 */
    private Type type = Type.LOCAL;

    /** local 实现参数。 */
    private final Local local = new Local();

    /** minio（S3 兼容）实现参数。 */
    private final Minio minio = new Minio();

    public Type getType() {
        return type;
    }

    public void setType(Type type) {
        this.type = type;
    }

    public Local getLocal() {
        return local;
    }

    public Minio getMinio() {
        return minio;
    }

    public enum Type {
        /** 本地文件系统实现。 */
        LOCAL,
        /** MinIO / S3 兼容对象存储实现（Task 7 提供）。 */
        MINIO
    }

    /** local 实现参数：base-dir 默认 {@code ${java.io.tmpdir}/forge-storage}。 */
    public static class Local {

        /** 存储根目录（key 相对它寻址）。 */
        private Path baseDir = Paths.get(System.getProperty("java.io.tmpdir"), "forge-storage");

        public Path getBaseDir() {
            return baseDir;
        }

        public void setBaseDir(Path baseDir) {
            this.baseDir = baseDir;
        }
    }

    /** minio（S3 兼容）实现参数（Task 7 装配时生效）。 */
    public static class Minio {

        /** S3 端点（如 https://minio.example.com）。 */
        private String endpoint;

        /** 访问密钥 ID。 */
        private String accessKey;

        /** 访问密钥。 */
        private String secretKey;

        /** 目标 bucket 名。 */
        private String bucket;

        /** 启动时 bucket 不存在是否自动创建。 */
        private boolean ensureBucket = true;

        public String getEndpoint() {
            return endpoint;
        }

        public void setEndpoint(String endpoint) {
            this.endpoint = endpoint;
        }

        public String getAccessKey() {
            return accessKey;
        }

        public void setAccessKey(String accessKey) {
            this.accessKey = accessKey;
        }

        public String getSecretKey() {
            return secretKey;
        }

        public void setSecretKey(String secretKey) {
            this.secretKey = secretKey;
        }

        public String getBucket() {
            return bucket;
        }

        public void setBucket(String bucket) {
            this.bucket = bucket;
        }

        public boolean isEnsureBucket() {
            return ensureBucket;
        }

        public void setEnsureBucket(boolean ensureBucket) {
            this.ensureBucket = ensureBucket;
        }
    }
}
