package io.github.luckybearbear.forge.contract.exchange;

import io.github.luckybearbear.forge.platform.core.ErrorCode;

/** 引入引出域错误码（EXCH- 前缀，登记于 docs/standards/error-codes.md）。 */
public enum ExchangeErrorCodes implements ErrorCode {

    EXCH_MODEL_NOT_FOUND("EXCH-0400", "模型未注册或参数无效: {}"),
    EXCH_NOT_FOUND("EXCH-0404", "任务或文件不存在: {}"),
    EXCH_CONFLICT("EXCH-0409", "状态冲突: {}"),
    EXCH_FILE_REJECTED("EXCH-0415", "文件类型不支持或超限: {}");

    private final String code;
    private final String defaultMessage;

    ExchangeErrorCodes(String code, String defaultMessage) {
        this.code = code;
        this.defaultMessage = defaultMessage;
    }

    @Override public String code() { return code; }
    @Override public String defaultMessage() { return defaultMessage; }
}
