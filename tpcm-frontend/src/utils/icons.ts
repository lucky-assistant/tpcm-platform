import type { Component } from 'vue'
import {
  Collection,
  Connection,
  DataBoard,
  Document,
  DocumentChecked,
  Folder,
  Grid,
  Link,
  Lock,
  Menu as IconMenu,
  Monitor,
  OfficeBuilding,
  Setting,
  Timer,
  Tools,
  Upload,
  User,
  UserFilled
} from '@element-plus/icons-vue'

/**
 * 全站统一菜单图标白名单注册表（侧边栏渲染与菜单管理图标选择器共享同一数据源）
 */
export const MENU_ICON_REGISTRY: Record<string, Component> = {
  DataBoard,
  Setting,
  OfficeBuilding,
  User,
  UserFilled,
  Lock,
  Menu: IconMenu,
  Collection,
  Timer,
  Tools,
  Connection,
  DocumentChecked,
  Monitor,
  Document,
  Folder,
  Grid,
  Link,
  Upload
}

export const MENU_ICON_NAMES: readonly string[] = Object.keys(MENU_ICON_REGISTRY)

export function resolveMenuIcon(name?: string): Component {
  return (name && MENU_ICON_REGISTRY[name]) || Document
}
