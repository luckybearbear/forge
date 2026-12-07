package io.github.luckybearbear.forge.starter.storage;

import io.github.luckybearbear.forge.platform.storage.StorageClient;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * S3 兼容对象存储实现（MinIO / 云 S3 / OSS / COS 端点，经
 * {@code forge.storage.type=s3} 装配）：key 为
 * {@code yyyyMM/<uuid>.<安全后缀>}，与 {@link LocalStorageClient} 同构。
 * S3 key 无路径语义（不解析、不拼接根目录），故 local 的越界 key
 * {@code IllegalArgumentException} 契约不适用于本实现——key 直传服务端。
 * delete/exists 幂等：S3 协议删除不存在的 key 本身即 204 成功。
 */
public class S3StorageClient implements StorageClient {

    private static final DateTimeFormatter MONTH_DIR = DateTimeFormatter.ofPattern("yyyyMM");

    private final S3Client s3;
    private final String bucket;

    public S3StorageClient(S3Client s3, String bucket) {
        this.s3 = s3;
        this.bucket = bucket;
    }

    @Override
    public String store(InputStream content, String filename, String contentType) {
        String key = newKey(filename);
        // RequestBody.fromInputStream 在本 SDK 版本（2.31.35）要求显式长度，
        // Excel 引入引出场景文件有界，故缓冲为字节后上传。
        byte[] bytes;
        try {
            bytes = content.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException("S3 存储读取输入流失败: " + key, e);
        }
        s3.putObject(PutObjectRequest.builder()
                        .bucket(bucket)
                        .key(key)
                        .contentType(contentType)
                        .build(),
                RequestBody.fromBytes(bytes));
        return key;
    }

    @Override
    public InputStream read(String key) {
        return s3.getObject(GetObjectRequest.builder().bucket(bucket).key(key).build());
    }

    @Override
    public void delete(String key) {
        s3.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key).build());
    }

    @Override
    public boolean exists(String key) {
        try {
            s3.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build());
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        }
    }

    /** 生成存储 key：{@code yyyyMM/<uuid><安全后缀>}（后缀见 {@link #extensionOf}）。 */
    static String newKey(String filename) {
        return YearMonth.now().format(MONTH_DIR) + "/" + UUID.randomUUID() + extensionOf(filename);
    }

    /**
     * 保留原文件后缀，仅保留 [A-Za-z0-9]，其余字符剥离（防 filename 携带路径片段）；
     * 无后缀、隐藏文件（dot 在首位，如 {@code .hidden}）或剥离后为空均返回空串。
     * 逻辑与 {@link LocalStorageClient} 的同名白名单一致。
     */
    static String extensionOf(String filename) {
        if (filename == null) {
            return "";
        }
        int dot = filename.lastIndexOf('.');
        if (dot <= 0) {
            return "";
        }
        StringBuilder ext = new StringBuilder();
        for (int i = dot + 1; i < filename.length(); i++) {
            char c = filename.charAt(i);
            if (c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9') {
                ext.append(c);
            }
        }
        return ext.isEmpty() ? "" : "." + ext;
    }
}
