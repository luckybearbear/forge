package io.github.luckybearbear.forge.demo.mold.controller.admin;

/**
 * admin 面模具列表行视图（exchange-web-components 冻结计划 Task 2 Interface 原文）：
 * {@code record MoldView(String id, String moldNumber, String name, String specification, String status)}
 * ——status 为枚举 name；id 本为 String UUID（全局 JacksonLongToStringModule 契约下亦无数值形态）。
 * 纯数据载体，实体→视图映射在控制器侧（app 包不反向依赖 controller.admin）。
 */
public record MoldView(String id, String moldNumber, String name, String specification,
        String status) {
}
