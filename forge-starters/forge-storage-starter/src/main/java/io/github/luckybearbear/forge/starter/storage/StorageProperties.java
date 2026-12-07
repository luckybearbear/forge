package io.github.luckybearbear.forge.starter.storage;

import java.nio.file.Path;
import java.nio.file.Paths;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * forge.storage.* 属性：{@code forge.storage.type} 选定实现（local|s3，默认 local），
 * 其余为各实现的连接参数。s3 各项在 type=local 时闲置。
 */
@ConfigurationProperties(prefix = "forge.storage")
public class StorageProperties {

    /** 存储实现类型：local（本地文件系统，默认）| s3（S3 兼容对象存储：MinIO/云 OSS/COS 等）。 */
    private Type type = Type.LOCAL;

    /** local 实现参数。 */
    private final Local local = new Local();

    /** s3（S3 兼容端点）实现参数。 */
    private final S3 s3 = new S3();

    public Type getType() {
        return type;
    }

    public void setType(Type type) {
        this.type = type;
    }

    public Local getLocal() {
        return local;
    }

    public S3 getS3() {
        return s3;
    }

    public enum Type {
        /** 本地文件系统实现。 */
        LOCAL,
        /** S3 兼容对象存储实现（MinIO、云 S3/OSS/COS 等端点）。 */
        S3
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

    /** s3（S3 兼容端点）实现参数。 */
    public static class S3 {

        /** S3 端点（如 http://127.0.0.1:9000 或云厂商 S3 兼容端点）。 */
        private String endpoint;

        /** 访问密钥 ID。 */
        private String accessKey;

        /** 访问密钥。 */
        private String secretKey;

        /** 目标 bucket 名。 */
        private String bucket;

        /**
         * 是否 path-style 寻址（{@code endpoint/bucket/key}）。RustFS/MinIO 必须 true（默认）；
         * 阿里 OSS/腾讯 COS 等云端点要求 virtual-host style，设 false。
         */
        private boolean pathStyle = true;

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

        public boolean isPathStyle() {
            return pathStyle;
        }

        public void setPathStyle(boolean pathStyle) {
            this.pathStyle = pathStyle;
        }

        public boolean isEnsureBucket() {
            return ensureBucket;
        }

        public void setEnsureBucket(boolean ensureBucket) {
            this.ensureBucket = ensureBucket;
        }
    }
}
