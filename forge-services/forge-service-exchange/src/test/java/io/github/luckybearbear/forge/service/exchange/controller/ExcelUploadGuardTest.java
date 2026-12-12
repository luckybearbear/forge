package io.github.luckybearbear.forge.service.exchange.controller;

import io.github.luckybearbear.forge.platform.core.BusinessException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 上传守卫单源单测（exchange-web-components 冻结计划 Task 1 Step 1）：三条断言照搬
 * {@code ExchangeAppController} javadoc 语义——①{@code .xlsx} zip 魔数过；②{@code .xls}
 * OLE2（{@code D0 CF 11 E0}）过；③{@code .xlsm}（zip 魔数 + 宏扩展名）与无魔数
 * {@code .xlsx} 抛 {@link BusinessException} 415（EXCH-0415）。守卫抽取后 app/admin 双端
 * 共用本单源（Review Focus 5：admin 端 415 宏拒绝不回归的行为根在这里）。
 */
class ExcelUploadGuardTest {

    /** zip 局部文件头（PK\x03\x04）：xlsx/xlsm 等 OPC 容器共有的魔数。 */
    private static final byte[] ZIP_MAGIC = {0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x06, 0x00};

    /** OLE2 复合文档魔数（D0 CF 11 E0）：二进制 .xls。 */
    private static final byte[] OLE2_MAGIC = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0,
            (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1};

    // ---- ① .xlsx zip 魔数过 ----

    @Test
    void xlsxWithZipMagicPasses() {
        assertThatCode(() -> ExcelUploadGuard.requireExcelMagic(ZIP_MAGIC, "in.xlsx"))
                .doesNotThrowAnyException();
    }

    // ---- ② .xls OLE2 魔数过 ----

    @Test
    void xlsWithOle2MagicPasses() {
        assertThatCode(() -> ExcelUploadGuard.requireExcelMagic(OLE2_MAGIC, "legacy.xls"))
                .doesNotThrowAnyException();
    }

    // ---- ③ 宏容器与无魔数文件抛 415 ----

    @Test
    void macroContainerAndMagiclessFileRejectedWith415() {
        // .xlsm：zip 魔数合法但扩展名不在白名单——宏拒绝（扩展名守卫在先）
        assertThatThrownBy(() -> ExcelUploadGuard.requireExcelMagic(ZIP_MAGIC, "macro.xlsm"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.errorCode().code()).isEqualTo("EXCH-0415");
                    assertThat(be.httpStatus()).isEqualTo(415);
                })
                .hasMessageContaining("macro.xlsm");

        // 无魔数 .xlsx：扩展名合法但内容非 Excel——magic number 守卫兜底
        assertThatThrownBy(() -> ExcelUploadGuard.requireExcelMagic(
                "not an excel".getBytes(), "fake.xlsx"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).httpStatus()).isEqualTo(415));
    }
}
