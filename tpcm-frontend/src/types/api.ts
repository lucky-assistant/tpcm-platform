/**
 * 全站 TypeScript 类型统一兼容导出入口
 * 说明：
 * 1. 核心契约已按领域拆分至 common.ts / auth.ts / system.ts；
 * 2. 新项目业务模块请按“一域一文件”建在 types/modules/<domain>.ts（禁止全部堆进单文件）；
 * 3. 本文件保留统一 re-export，保证历史 import('@/types/api') 100% 向后兼容。
 */
export * from './common'
export * from './auth'
export * from './system'
