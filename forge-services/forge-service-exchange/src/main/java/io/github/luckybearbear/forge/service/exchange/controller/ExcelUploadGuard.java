package io.github.luckybearbear.forge.service.exchange.controller;

import io.github.luckybearbear.forge.contract.exchange.ExchangeErrorCodes;
import io.github.luckybearbear.forge.platform.core.BusinessException;

/**
 * Excel 上传守卫（单源，双端共用——exchange-web-components 冻结计划 Task 1 Step 2 自
 * {@code ExchangeAppController} 逐字迁出；admin 侧 {@code ExchangeAdminController} 导入端点
 * 调同一守卫，语义漂移以 app 侧为准、测试钉死：{@code ExcelUploadGuardTest} 三条断言 +
 * 双端集成测试 415 断言）。
 *
 * <p><b>上传双守卫</b>（spec §9 宏拒绝裁定）：① 扩展名白名单 {@code .xlsx/.xls}（大小写不敏感）
 * ——宏容器（.xlsm/.xltm）同为 zip 魔数，仅凭 magic number 放行即绕过宏拒绝；② magic number
 * {@code 50 4B}（zip）或 {@code D0 CF 11 E0}（xls OLE2）——不只看扩展名。任一不满足
 * EXCH-0415（HTTP 415）。
 */
public final class ExcelUploadGuard {

    private ExcelUploadGuard() {
    }

    /** 非白名单扩展名或魔数不匹配 → EXCH-0415（HTTP 415），抛出即拒绝。 */
    public static void requireExcelMagic(byte[] content, String filename) {
        String lower = filename.toLowerCase();
        if (!lower.endsWith(".xlsx") && !lower.endsWith(".xls")) {
            throw BusinessException.of(ExchangeErrorCodes.EXCH_FILE_REJECTED, filename)
                    .withHttpStatus(415);
        }
        boolean zip = content.length >= 2
                && (content[0] & 0xFF) == 0x50 && (content[1] & 0xFF) == 0x4B;
        boolean ole2 = content.length >= 4
                && (content[0] & 0xFF) == 0xD0 && (content[1] & 0xFF) == 0xCF
                && (content[2] & 0xFF) == 0x11 && (content[3] & 0xFF) == 0xE0;
        if (!zip && !ole2) {
            throw BusinessException.of(ExchangeErrorCodes.EXCH_FILE_REJECTED, filename)
                    .withHttpStatus(415);
        }
    }
}
