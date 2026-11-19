package io.github.luckybearbear.forge.starter.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalStorageClientTest {

    @Test
    void storeReadExistsDeleteRoundtrip(@TempDir Path dir) throws Exception {
        var client = new LocalStorageClient(dir);
        var key = client.store(new ByteArrayInputStream("hello".getBytes()), "a.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        assertThat(client.exists(key)).isTrue();
        try (var in = client.read(key)) {
            assertThat(new String(in.readAllBytes())).isEqualTo("hello");
        }
        assertThat(key).endsWith(".xlsx");
        client.delete(key);
        assertThat(client.exists(key)).isFalse();
    }

    @Test
    void readRejectsTraversalAndAbsoluteKeys(@TempDir Path dir) {
        var client = new LocalStorageClient(dir);
        assertThatThrownBy(() -> client.read("../escape.txt"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("../escape.txt");
        assertThatThrownBy(() -> client.read("/etc/escape.txt"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.read(absoluteKeyOutside(dir)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deleteRejectsTraversalKeyAndKeepsOutsideFileIntact(@TempDir Path dir) throws Exception {
        var client = new LocalStorageClient(dir);
        Path outside = dir.resolve("../outside-victim.txt").normalize();
        Files.writeString(outside, "do-not-delete-me");
        assertThatThrownBy(() -> client.delete("../outside-victim.txt"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("../outside-victim.txt");
        assertThat(outside).exists();
        assertThat(Files.readString(outside)).isEqualTo("do-not-delete-me");
    }

    @Test
    void deleteRejectsAbsoluteKeys(@TempDir Path dir) {
        var client = new LocalStorageClient(dir);
        assertThatThrownBy(() -> client.delete("/etc/escape.txt"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.delete(absoluteKeyOutside(dir)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void existsRejectsTraversalAndAbsoluteKeys(@TempDir Path dir) {
        var client = new LocalStorageClient(dir);
        assertThatThrownBy(() -> client.exists("../escape"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.exists("/etc/escape"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.exists(absoluteKeyOutside(dir)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void storeMaliciousFilenameStaysInsideBaseDir(@TempDir Path dir) throws Exception {
        var client = new LocalStorageClient(dir);
        var key = client.store(new ByteArrayInputStream("evil-content".getBytes()), "a./../../evil",
                "application/octet-stream");
        assertThat(key).doesNotContain("..");
        assertThat(dir.resolve(key).toAbsolutePath().normalize())
                .startsWith(dir.toAbsolutePath().normalize());
        assertThat(client.exists(key)).isTrue();
        try (var in = client.read(key)) {
            assertThat(new String(in.readAllBytes())).isEqualTo("evil-content");
        }
        client.delete(key);
        assertThat(client.exists(key)).isFalse();
    }

    @Test
    void storeHiddenFileStyleFilenameGetsNoExtension(@TempDir Path dir) throws Exception {
        var client = new LocalStorageClient(dir);
        var key = client.store(new ByteArrayInputStream("hidden".getBytes()), ".hidden",
                "application/octet-stream");
        assertThat(key).doesNotContain(".");
        client.delete(key);
    }

    /** 构造一个绝对路径 key（Windows 带盘符 / Linux 根路径），指向 baseDir 之外。 */
    private static String absoluteKeyOutside(Path baseDir) {
        return baseDir.getRoot().resolve("forge-escape-probe.txt").toAbsolutePath().toString();
    }
}
