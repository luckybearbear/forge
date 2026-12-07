package io.github.luckybearbear.forge.service.exchange.app;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 清理器仅委托（本任务不起容器直调验证；@Scheduled 生效依赖 job-starter @EnableScheduling 恒开基线）。 */
class RetentionCleanerTest {

    private final ExchangeFileService fileService = mock(ExchangeFileService.class);
    private final ExchangeProperties properties = new ExchangeProperties();
    private final RetentionCleaner cleaner = new RetentionCleaner(fileService, properties);

    @Test
    void delegatesCleanupWithNowMinusRetentionDays() {
        Instant before = Instant.now();

        cleaner.cleanExpired();

        ArgumentCaptor<Instant> cutoff = ArgumentCaptor.forClass(Instant.class);
        verify(fileService).cleanupExpired(cutoff.capture());
        Instant expectedMin = before.minus(Duration.ofDays(properties.getRetentionDays()));
        assertThat(cutoff.getValue())
                .isCloseTo(expectedMin, within(Duration.ofSeconds(60)));
    }

    @Test
    void honoursConfiguredRetentionDays() {
        properties.setRetentionDays(30);
        Instant before = Instant.now();

        cleaner.cleanExpired();

        ArgumentCaptor<Instant> cutoff = ArgumentCaptor.forClass(Instant.class);
        verify(fileService).cleanupExpired(cutoff.capture());
        assertThat(cutoff.getValue())
                .isCloseTo(before.minus(Duration.ofDays(30)), within(Duration.ofSeconds(60)));
    }

    @Test
    void propagatesCleanedCount() {
        when(fileService.cleanupExpired(any(Instant.class))).thenReturn(3);
        assertThat(cleaner.cleanExpired()).isEqualTo(3);
    }
}
