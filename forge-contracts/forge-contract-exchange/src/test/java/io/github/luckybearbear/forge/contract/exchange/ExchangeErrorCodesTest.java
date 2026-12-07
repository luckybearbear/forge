package io.github.luckybearbear.forge.contract.exchange;

import java.util.Arrays;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class ExchangeErrorCodesTest {

    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Z][A-Z0-9]{1,9}-\\d{4}$");

    /** 其余契约模块的已登记错误码（contracts-first 冻结签名，防跨模块撞码）。 */
    private static final Set<String> FOREIGN_CODES = Set.of(
            "MOLD-0404",
            "TENANT-0404", "TENANT-0409", "TENANT-0423",
            "IDENT-0400", "IDENT-0401", "IDENT-0404", "IDENT-0409",
            "ORG-0404", "ORG-0409", "ORG-0414",
            "AUTH-0404", "AUTH-0409", "AUTH-0414");

    @Test
    void allCodesFollowSegmentedPatternAndExchangePrefix() {
        for (ExchangeErrorCodes code : ExchangeErrorCodes.values()) {
            assertThat(code.code()).matches(CODE_PATTERN);
            assertThat(code.code()).startsWith("EXCH-");
        }
    }

    @Test
    void codesAreUniqueWithinAndAcrossContractModules() {
        Set<String> own = Arrays.stream(ExchangeErrorCodes.values())
                .map(ExchangeErrorCodes::code)
                .collect(Collectors.toSet());
        assertThat(own).hasSize(ExchangeErrorCodes.values().length);
        assertThat(own).doesNotContainAnyElementsOf(FOREIGN_CODES);
    }

    @Test
    void defaultMessagesAreNonEmptyWithSingleTrailingPlaceholder() {
        for (ExchangeErrorCodes code : ExchangeErrorCodes.values()) {
            String message = code.defaultMessage();
            assertThat(message).isNotBlank();
            int placeholders = (message.length() - message.replace("{}", "").length()) / 2;
            if (placeholders > 0) {
                assertThat(placeholders).as("%s 占位符个数", code).isEqualTo(1);
                assertThat(message).as("%s 占位符位置", code).endsWith(": {}");
            }
        }
    }

    @Test
    void pinnedContractCodesAndMessages() {
        assertThat(ExchangeErrorCodes.EXCH_MODEL_NOT_FOUND.code()).isEqualTo("EXCH-0400");
        assertThat(ExchangeErrorCodes.EXCH_MODEL_NOT_FOUND.defaultMessage()).isEqualTo("模型未注册或参数无效: {}");
        assertThat(ExchangeErrorCodes.EXCH_NOT_FOUND.code()).isEqualTo("EXCH-0404");
        assertThat(ExchangeErrorCodes.EXCH_NOT_FOUND.defaultMessage()).isEqualTo("任务或文件不存在: {}");
        assertThat(ExchangeErrorCodes.EXCH_CONFLICT.code()).isEqualTo("EXCH-0409");
        assertThat(ExchangeErrorCodes.EXCH_CONFLICT.defaultMessage()).isEqualTo("状态冲突: {}");
        assertThat(ExchangeErrorCodes.EXCH_FILE_REJECTED.code()).isEqualTo("EXCH-0415");
        assertThat(ExchangeErrorCodes.EXCH_FILE_REJECTED.defaultMessage()).isEqualTo("文件类型不支持或超限: {}");
    }

    @Test
    void allFourContractCodesAreDeclared() {
        assertThat(ExchangeErrorCodes.values()).hasSize(4);
    }
}
