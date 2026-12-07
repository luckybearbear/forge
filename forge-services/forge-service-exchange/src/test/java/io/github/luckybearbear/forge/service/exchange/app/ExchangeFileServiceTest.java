package io.github.luckybearbear.forge.service.exchange.app;

import io.github.luckybearbear.forge.contract.exchange.ExchangeErrorCodes;
import io.github.luckybearbear.forge.platform.core.BusinessException;
import io.github.luckybearbear.forge.platform.storage.StorageClient;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeFileEntity;
import io.github.luckybearbear.forge.service.exchange.domain.ExchangeFileRepository;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 纯 Mockito 版（计划 856-898 模板）：store 正常/超限拒、open 缺失 404、清理三态。 */
class ExchangeFileServiceTest {

    private final StorageClient storage = mock(StorageClient.class);
    private final ExchangeFileRepository files = mock(ExchangeFileRepository.class);
    private final ExchangeFileService service =
            new ExchangeFileService(storage, files, new ExchangeProperties());

    @Test
    void storePersistsStorageObjectAndMetadata() {
        when(storage.store(any(InputStream.class), anyString(), anyString())).thenReturn("key-1");
        when(files.save(any(ExchangeFileEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        byte[] content = "hello-excel".getBytes();
        ExchangeFileEntity saved =
                service.store(new ByteArrayInputStream(content), "a.xlsx", "application/octet-stream");

        assertThat(saved.getStorageKey()).isEqualTo("key-1");
        assertThat(saved.getFilename()).isEqualTo("a.xlsx");
        assertThat(saved.getContentType()).isEqualTo("application/octet-stream");
        assertThat(saved.getSizeBytes()).isEqualTo(content.length);
        verify(storage).store(any(InputStream.class), anyString(), anyString());
        verify(files).save(any(ExchangeFileEntity.class));
    }

    @Test
    void rejectsOversizeFile() {
        var big = new ByteArrayInputStream(new byte[21 * 1024 * 1024]);
        assertThatThrownBy(() -> service.store(big, "a.xlsx", "application/octet-stream"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).errorCode().code())
                .isEqualTo(ExchangeErrorCodes.EXCH_FILE_REJECTED.code());
        verify(storage, never()).store(any(), anyString(), anyString());
        verify(files, never()).save(any());
    }

    @Test
    void openThrowsNotFoundForMissingFile() {
        when(files.findById("missing")).thenReturn(java.util.Optional.empty());
        assertThatThrownBy(() -> service.open("missing"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).errorCode().code())
                .isEqualTo(ExchangeErrorCodes.EXCH_NOT_FOUND.code());
    }

    @Test
    void readContentDelegatesToStorageByStorageKey() {
        ExchangeFileEntity file = new ExchangeFileEntity("k", "a.xlsx", "application/octet-stream", 1L);
        when(files.findById("f1")).thenReturn(java.util.Optional.of(file));
        InputStream expected = new ByteArrayInputStream(new byte[0]);
        when(storage.read("k")).thenReturn(expected);

        assertThat(service.readContent("f1")).isSameAs(expected);
        verify(storage).read("k");
    }

    @Test
    void cleanupSoftDeletesMetadataAndStorageObject() {
        when(files.findExpiredBefore(any(Instant.class))).thenReturn(List.of(stubFile()));
        int n = service.cleanupExpired(Instant.now());
        assertThat(n).isEqualTo(1);
        verify(storage).delete(anyString());
        verify(files).softDeleteAll(anyList());
    }

    @Test
    void cleanupWithoutExpiredFilesIsNoop() {
        when(files.findExpiredBefore(any(Instant.class))).thenReturn(List.of());
        assertThat(service.cleanupExpired(Instant.now())).isZero();
        verify(storage, never()).delete(anyString());
        verify(files, never()).softDeleteAll(anyList());
    }

    @Test
    void cleanupLoopsWhileFullBatchesAreReturned() {
        List<ExchangeFileEntity> fullBatch = IntStream.range(0, ExchangeFileRepository.EXPIRED_BATCH_LIMIT)
                .mapToObj(i -> stubFile()).toList();
        when(files.findExpiredBefore(any(Instant.class)))
                .thenReturn(fullBatch)
                .thenReturn(List.of());

        int n = service.cleanupExpired(Instant.now());

        assertThat(n).isEqualTo(ExchangeFileRepository.EXPIRED_BATCH_LIMIT);
        verify(files, times(2)).findExpiredBefore(any(Instant.class));
        verify(storage, times(ExchangeFileRepository.EXPIRED_BATCH_LIMIT)).delete(anyString());
        verify(files, times(1)).softDeleteAll(anyList()); // 第二批为空即取尽，不再软删
    }

    /** StubFile：以实体真实构造器造一行（storage_key="k"，演化构造按实际调整——见任务报告）。 */
    private static ExchangeFileEntity stubFile() {
        return new ExchangeFileEntity("k", "a.xlsx", "application/octet-stream", 1L);
    }
}
