package io.github.luckybearbear.forge.platform.storage;

import java.io.InputStream;

/** 文件存储抽象 SPI。Phase 3 提供本地/对象存储实现与文件中心。 */
public interface StorageClient {

    /** 返回存储 key。 */
    String store(InputStream content, String filename, String contentType);

    InputStream read(String key);

    /** 删除指定 key 的对象；key 不存在时静默成功（幂等）。 */
    void delete(String key);

    /** 判断指定 key 的对象是否存在。 */
    boolean exists(String key);
}
