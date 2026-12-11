/**
 * 文件下载工具（模板 / 源文件 / 错误报告 / 导出产物三处下载共用）：shared `download()` 取 blob →
 * 从 `Content-Disposition` 解析文件名 → `URL.createObjectURL` + `<a download>` 触发保存 → 释放 Object URL。
 *
 * 现状提示：admin 面 `/admin-api/exchange/**` 端点随"租户身份进管理台"裁定裁缓 v2，尚不存在——
 * 本工具是组件资产（单测 mock API 层），不应挂到菜单/路由上。
 */
import { download } from '@forge/web-shared';

/** 响应头缺 Content-Disposition（或不可解析）时的回落文件名。 */
export const DEFAULT_DOWNLOAD_FILENAME = '下载文件';

/** `filename*=UTF-8''<percent-encoded>`（RFC 5987）——捕获组为 `<charset>'<lang>'<value>`。 */
const EXTENDED_FILENAME = /filename\*\s*=\s*(?:"([^"]*)"|([^;]*))/i;

/** `filename="..."`（回落形态；RFC 6266 亦允许无引号 token）——不匹配 `filename*=`。 */
const PLAIN_FILENAME = /filename\s*=\s*(?:"((?:[^"\\]|\\.)*)"|([^;]*))/i;

function decodeExtendedFilename(raw: string | undefined): string | null {
  if (!raw) return null;
  const [charset, , value] = raw.split("'");
  if (!value || charset.toLowerCase() !== 'utf-8') return null;
  try {
    return decodeURIComponent(value.trim()) || null;
  } catch {
    return null; // 畸形 percent 序列 → 交回落形态
  }
}

/**
 * 从 `Content-Disposition` 头解析文件名（Review Focus 2：两形态）。
 *
 * 优先 `filename*=UTF-8''<percent-encoded>`（后端 `ContentDisposition.attachment().filename(..., UTF_8)`
 * 的产物，`decodeURIComponent` 还原中文），回落 `filename="..."`（部分代理降级形态）；均无或不可解析
 * 返回 `null`（调用方自行回落 {@link DEFAULT_DOWNLOAD_FILENAME}）。
 */
export function contentDispositionFilename(header: string | undefined): string | null {
  if (!header) return null;
  const extended = EXTENDED_FILENAME.exec(header);
  const fromExtended = decodeExtendedFilename(extended?.[1] ?? extended?.[2]);
  if (fromExtended !== null) return fromExtended;
  const plain = PLAIN_FILENAME.exec(header);
  const name = (plain?.[1] ?? plain?.[2] ?? '').trim();
  return name || null;
}

function headerOf(headers: Record<string, unknown>, name: string): string | undefined {
  const value = headers[name] ?? headers[name.toUpperCase()];
  return typeof value === 'string' ? value : undefined;
}

/**
 * 下载并触发浏览器保存：`download(url)` → 解析文件名（缺头回落 {@link DEFAULT_DOWNLOAD_FILENAME}）→
 * `<a download>` 点击 → 释放 Object URL。
 *
 * 失败（网络/HTTP 错误码）由 `download()` reject——toast 已由 shared 拦截器统一弹，调用方按需捕获。
 */
export async function saveDownload(url: string): Promise<void> {
  const response = await download(url);
  const filename =
    contentDispositionFilename(
      headerOf(response.headers as Record<string, unknown>, 'content-disposition'),
    ) ?? DEFAULT_DOWNLOAD_FILENAME;
  const objectUrl = URL.createObjectURL(response.data);

  const anchor = document.createElement('a');
  anchor.href = objectUrl;
  anchor.download = filename;
  anchor.hidden = true;
  document.body.appendChild(anchor); // Firefox 要求锚点在文档内才触发下载
  try {
    anchor.click();
  } finally {
    anchor.remove();
  }
  // 下一轮任务再释放：给浏览器一个回合取走 blob（个别浏览器同步 revoke 会中断下载）
  setTimeout(() => URL.revokeObjectURL(objectUrl), 0);
}
