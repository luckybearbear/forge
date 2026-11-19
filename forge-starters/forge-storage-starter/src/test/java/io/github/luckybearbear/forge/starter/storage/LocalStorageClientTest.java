package io.github.luckybearbear.forge.starter.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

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
}
