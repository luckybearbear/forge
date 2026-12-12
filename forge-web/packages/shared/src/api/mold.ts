/**
 * 模具域（/molds——后端 MoldAdminController 单端点，双端前缀自动前插 /admin-api）。
 *
 * 契约：keyword 可空（null/blank 不过滤——moldNumber/name 不分大小写 contains）；
 * page 从 0 起、size 缺省 20；返回裸数组（后端 PageRequest content 列表形态，无 total）。
 */
import type { MoldView } from '../types';
import { get } from '../index';

/** 模具分页列表（keyword 可选过滤；缺省时仅发 page/size 两键）。 */
export function listMolds(params: {
  keyword?: string;
  page: number;
  size: number;
}): Promise<MoldView[]> {
  return get('/molds', params);
}
