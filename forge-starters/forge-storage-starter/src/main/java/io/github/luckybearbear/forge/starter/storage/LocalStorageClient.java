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
        Path target = baseDir.resolve(key);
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
            return Files.newInputStream(baseDir.resolve(key));
        } catch (IOException e) {
            throw new UncheckedIOException("本地存储读取失败: " + key, e);
        }
    }

    @Override
    public void delete(String key) {
        try {
            Files.deleteIfExists(baseDir.resolve(key));
        } catch (IOException e) {
            throw new UncheckedIOException("本地存储删除失败: " + key, e);
        }
    }

    @Override
    public boolean exists(String key) {
        return Files.exists(baseDir.resolve(key));
    }

    /** 保留原文件后缀（含点）；无后缀返回空串。 */
    private static String extensionOf(String filename) {
        int dot = filename == null ? -1 : filename.lastIndexOf('.');
        return dot < 0 ? "" : filename.substring(dot);
    }
}
