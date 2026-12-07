package io.github.luckybearbear.forge.starter.storage;

import org.junit.jupiter.api.Test;
import java.util.regex.Pattern;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 纯单测兜底（无 Docker 环境下集成测试跳过时仍绿的逻辑锚点）：
 * S3 key 生成（{@code yyyyMM/<uuid>.<安全后缀>}）与后缀白名单剥离。
 */
class S3StorageClientTest {

    private static final Pattern KEY_PATTERN = Pattern.compile("^\\d{6}/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}(\\.[A-Za-z0-9]+)?$");

    @Test
    void newKeyFollowsMonthDirUuidSafeExtShape() {
        var key = S3StorageClient.newKey("report.xlsx");
        assertThat(key).endsWith(".xlsx").matches(KEY_PATTERN);
        assertThat(key.substring(0, 6)).isEqualTo(java.time.YearMonth.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMM")));
    }

    @Test
    void newKeyStripsPathFragmentsFromMaliciousFilename() {
        var key = S3StorageClient.newKey("a./../../evil");
        assertThat(key).doesNotContain("..").endsWith(".evil").matches(KEY_PATTERN);
    }

    @Test
    void extensionOfKeepsAlphanumericOnly() {
        assertThat(S3StorageClient.extensionOf("a.xlsx")).isEqualTo(".xlsx");
        assertThat(S3StorageClient.extensionOf("archive.tar.gz")).isEqualTo(".gz");
        assertThat(S3StorageClient.extensionOf("file.PDF")).isEqualTo(".PDF");
        assertThat(S3StorageClient.extensionOf("we!i@r#d$.t%x^t")).isEqualTo(".txt");
    }

    @Test
    void extensionOfReturnsEmptyForNullHiddenOrMissingSuffix() {
        assertThat(S3StorageClient.extensionOf(null)).isEmpty();
        assertThat(S3StorageClient.extensionOf("noext")).isEmpty();
        assertThat(S3StorageClient.extensionOf(".hidden")).isEmpty();
    }

    @Test
    void extensionOfStripsEverythingAfterLastDotOutsideWhitelist() {
        // 末个点之后无任何 [A-Za-z0-9]——整体放弃后缀而非留裸点
        assertThat(S3StorageClient.extensionOf("file.!!!")).isEmpty();
    }
}
