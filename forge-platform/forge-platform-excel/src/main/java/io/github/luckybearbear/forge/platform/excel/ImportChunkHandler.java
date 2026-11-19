package io.github.luckybearbear.forge.platform.excel;

import java.util.List;

/**
 * 导入分批回调：解析器按 chunkSize 分批投递 {@link RowResult}。
 * 返回 false 表示请求停止（协作式取消探针）：解析器不再投递后续分批。
 */
@FunctionalInterface
public interface ImportChunkHandler<T> {

    /**
     * @param chunk 一批解析结果（不超过 chunkSize 行）
     * @return false 请求停止解析/投递，true 继续
     */
    boolean onChunk(List<RowResult<T>> chunk);
}
