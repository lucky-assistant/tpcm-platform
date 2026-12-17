/**
 * 独立业务扩展模块根包（与 {@code tpcm-system} 权限底座物理隔离）
 * <p>
 * 推荐分包与演进规范（详见 {@code docs/15-开发规范、测试指南与常见问题排障(FAQ).md}）：
 * <ol>
 *     <li><b>外层按业务域划界</b>：在当前根包下为每个业务域建立一级子包，例如 {@code biz.order}、{@code biz.device}；</li>
 *     <li><b>内层默认简洁 MVC</b>：每个业务域内部按 {@code controller / service / mapper / domain.{entity,dto,vo}} 组织，
 *     复杂跨服务编排按需增加 {@code manager} 层；高复杂核心域允许局部引入轻量 DDD 领域模型；</li>
 *     <li><b>跨域调用铁律</b>：严禁 A 业务域的 Service 直接注入 B 业务域的 Mapper，跨业务域一律通过对方 Service 交互；</li>
 *     <li><b>三阶段演进</b>：1~8 个业务域留在 {@code tpcm-biz} 内分包管理；8+ 业务域按需将成熟子域包平迁拆为同级
 *     Maven 子模块（如 {@code tpcm-order}），由 {@code tpcm-admin} 聚合装配即可。</li>
 * </ol>
 * </p>
 */
package com.acjs.tpcm.biz;
