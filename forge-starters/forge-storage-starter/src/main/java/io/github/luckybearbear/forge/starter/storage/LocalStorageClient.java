package io.github.luckybearbear.forge.starter.storage;

import io.github.luckybearbear.forge.platform.storage.StorageClient;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * 本地文件系统实现：文件落在 {@code baseDir/<yyyyMM>/<uuid>.<原后缀>}，
 * store 返回的 key 即相对路径（正斜杠分隔，跨平台寻址）；delete/exists 幂等。
 */
public class LocalStorageClient implements StorageClient {

    private static final DateTimeFormatter MONTH_DIR = DateTimeFormatter.ofPattern("yyyyMM");

    private final Path baseDir;

    public LocalStorageClient(Path baseDir) {
        this.baseDir = baseDir;
    }

    @Override
    public String store(InputStream content, String filename, String contentType) {
        String key = YearMonth.now().format(MONTH_DIR) + "/" + UUID.randomUUID() + extensionOf(filename);
        Path target = resolveKey(key);
        try {
            Files.createDirectories(target.getParent());
            Files.copy(content, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("本地存储写入失败: " + key, e);
        }
        return key;
    }

    @Override
    public InputStream read(String key) {
        try {
            return Files.newInputStream(resolveKey(key));
        } catch (IOException e) {
            throw new UncheckedIOException("本地存储读取失败: " + key, e);
        }
    }

    @Override
    public void delete(String key) {
        try {
            Files.deleteIfExists(resolveKey(key));
        } catch (IOException e) {
            throw new UncheckedIOException("本地存储删除失败: " + key, e);
        }
    }

    @Override
    public boolean exists(String key) {
        return Files.exists(resolveKey(key));
    }

    /**
     * 将 key 解析为 baseDir 内的绝对路径；路径穿越（{@code ../x}）或绝对路径
     * （{@code /etc/x}、{@code C:/x}，resolve 会整体替换）越出 baseDir 时抛
     * {@link IllegalArgumentException}，杜绝任意读/删/写逃逸。
     */
    private Path resolveKey(String key) {
        Path root = baseDir.toAbsolutePath().normalize();
        Path resolved = root.resolve(key).normalize();
        if (!resolved.startsWith(root)) {
            throw new IllegalArgumentException("非法存储 key, 越出 baseDir: " + key);
        }
        return resolved;
    }

    /**
     * 保留原文件后缀，仅保留 [A-Za-z0-9]，其余字符剥离（防 filename 携带路径片段）；
     * 无后缀、隐藏文件（dot 在首位，如 {@code .hidden}）或剥离后为空均返回空串。
     */
    private static String extensionOf(String filename) {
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
