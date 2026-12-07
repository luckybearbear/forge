package io.github.luckybearbear.forge.service.exchange.app;

import io.github.luckybearbear.forge.contract.exchange.ExchangeErrorCodes;
import io.github.luckybearbear.forge.platform.core.BusinessException;
import io.github.luckybearbear.forge.platform.storage.StorageClient;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeFileEntity;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeFileRepository;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 引入引出文件应用服务（spec §5.3）：上传/导出文件的存储本体（StorageClient，key 自管寻址）
 * + 元数据行（exchange_file 租户表）登记，与保留期清理。
 *
 * <p>大小上限校验：{@link #store} 有界读入（上限 +1 字节即拒）——缓冲内存被 max-file-size-bytes
 * 封顶，超限抛 {@link BusinessException}（EXCH-0415，HTTP 415），不触达存储。
 * {@link #open}/{@link #readContent} 跨租户不可见由 @TenantId 判别式天然 404（EXCH-0404）。
 * {@link #cleanupExpired} 先删存储对象（delete 幂等，崩溃重跑安全）后软删元数据，按
 * {@link ExchangeFileRepository#EXPIRED_BATCH_LIMIT} 分批循环清，返回本轮清理文件数。
 */
@Service
public class ExchangeFileService {

    private static final int READ_CHUNK = 8192;

    private final StorageClient storage;
    private final ExchangeFileRepository files;
    private final ExchangeProperties properties;

    public ExchangeFileService(StorageClient storage, ExchangeFileRepository files,
            ExchangeProperties properties) {
        this.storage = storage;
        this.files = files;
        this.properties = properties;
    }

    /**
     * 登记文件：有界读入校验大小上限 → StorageClient 写本体（返回 key 自管寻址）→ 元数据行落库。
     *
     * @throws BusinessException EXCH-0415（HTTP 415）内容超过 forge.exchange.max-file-size-bytes
     */
    @Transactional
    public ExchangeFileEntity store(InputStream content, String filename, String contentType) {
        long max = properties.getMaxFileSizeBytes();
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[READ_CHUNK];
        long total = 0;
        int read;
        try {
            while ((read = content.read(chunk)) != -1) {
                total += read;
                if (total > max) {
                    throw BusinessException.of(ExchangeErrorCodes.EXCH_FILE_REJECTED, filename)
                            .withHttpStatus(415);
                }
                buffer.write(chunk, 0, read);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("读取上传文件流失败: " + filename, e);
        }
        String storageKey = storage.store(new ByteArrayInputStream(buffer.toByteArray()), filename,
                contentType);
        return files.save(new ExchangeFileEntity(storageKey, filename, contentType, total));
    }

    /** 按 fileId 取元数据（跨租户/软删行由判别式与 @SoftDelete 天然不可见）→ EXCH-0404（HTTP 404）。 */
    @Transactional(readOnly = true)
    public ExchangeFileEntity open(String fileId) {
        return files.findById(fileId)
                .orElseThrow(() -> BusinessException.of(ExchangeErrorCodes.EXCH_NOT_FOUND, fileId)
                        .withHttpStatus(404));
    }

    /** 读文件内容流（先 open 得 storage key，再向 StorageClient 取本体流）。 */
    @Transactional(readOnly = true)
    public InputStream readContent(String fileId) {
        return storage.read(open(fileId).getStorageKey());
    }

    /**
     * 清理保留期外（created_at &lt; cutoff）的文件：存储对象先删（幂等，可安全重跑）、元数据后软删，
     * 按 {@link ExchangeFileRepository#EXPIRED_BATCH_LIMIT} 分批循环至取尽，返回清理文件数。
     */
    @Transactional
    public int cleanupExpired(Instant cutoff) {
        int cleaned = 0;
        List<ExchangeFileEntity> batch;
        while (!(batch = files.findExpiredBefore(cutoff)).isEmpty()) {
            for (ExchangeFileEntity file : batch) {
                storage.delete(file.getStorageKey());
            }
            files.softDeleteAll(batch);
            cleaned += batch.size();
            if (batch.size() < ExchangeFileRepository.EXPIRED_BATCH_LIMIT) {
                break;
            }
        }
        return cleaned;
    }
}
