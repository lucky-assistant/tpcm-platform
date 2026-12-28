<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref, type Component } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  ArrowDown,
  Bell,
  Brush,
  DataBoard,
  Expand,
  Fold,
  SwitchButton,
  UserFilled
} from '@element-plus/icons-vue'
import { triggerSseTestNotifyApi } from '@/api/sse'
import { useAuthStore } from '@/stores/auth'
import { useNotifyStore } from '@/stores/notify'
import { useTheme } from '@/composables/useTheme'
import { useSse } from '@/composables/useSse'
import { clearDynamicRoutes } from '@/router/dynamicRoutes'
import { resolveMenuIcon } from '@/utils/icons'
import type { CornerNotifyLevel, MenuTreeVO } from '@/types/api'
import logoUrl from '@/assets/logo.svg'

/**
 * 后台管理系统标准主布局组件
 * 结构：左侧后端动态菜单栏 + 顶部状态工具栏 + 主业务路由画布
 */

interface NavItem {
  id: string
  path: string
  title: string
  icon: Component
  external?: boolean
}

function normalizeNavPath(rawPath: string): { path: string; external: boolean } {
  const trimmed = rawPath.trim()
  if (/^https?:\/\//i.test(trimmed)) {
    return { path: trimmed, external: true }
  }
  const normalized = '/' + trimmed.replace(/^\/+|\/+$/g, '')
  return { path: normalized, external: false }
}

interface NavGroup {
  key: string
  title: string
  items: NavItem[]
}

function resolveIcon(name?: string): Component {
  return resolveMenuIcon(name)
}

const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()
const notifyStore = useNotifyStore()
const { sidebarCollapsed, toggleSidebar, openThemeDrawer } = useTheme()
const { sseConnected, startSse, stopSse } = useSse()

/** 由后端 /auth/me 下发的 menus 树动态生成侧边栏导航（支持隐藏菜单过滤与外链） */
const visibleNavGroups = computed<NavGroup[]>(() => {
  const groups: NavGroup[] = [
    {
      key: 'overview',
      title: '概览',
      items: [{ id: 'dashboard', path: '/dashboard', title: '工作台', icon: DataBoard }]
    }
  ]

  const topMenus: NavItem[] = []
  const collectVisiblePages = (nodes: MenuTreeVO[]): NavItem[] => {
    const list: NavItem[] = []
    for (const node of nodes) {
      if (node.visibleFlag === 0) continue
      if (node.menuType === 2 && node.routePath) {
        const { path, external } = normalizeNavPath(node.routePath)
        list.push({
          id: String(node.id),
          path,
          title: node.menuName,
          icon: resolveIcon(node.iconName),
          external
        })
      }
      if (node.children && node.children.length > 0) {
        list.push(...collectVisiblePages(node.children))
      }
    }
    return list
  }

  for (const root of authStore.menus) {
    if (root.visibleFlag === 0) continue
    if (root.menuType === 1) {
      const items = collectVisiblePages(root.children || [])
      if (items.length > 0) {
        groups.push({
          key: `dir_${root.id}`,
          title: root.menuName,
          items
        })
      }
    } else if (root.menuType === 2 && root.routePath) {
      const { path, external } = normalizeNavPath(root.routePath)
      topMenus.push({
        id: String(root.id),
        path,
        title: root.menuName,
        icon: resolveIcon(root.iconName),
        external
      })
      if (root.children && root.children.length > 0) {
        topMenus.push(...collectVisiblePages(root.children))
      }
    }
  }

  if (topMenus.length > 0) {
    groups.push({ key: 'custom_root', title: '业务功能', items: topMenus })
  }

  groups.push({
    key: 'account',
    title: '个人设置',
    items: [{ id: 'profile', path: '/profile', title: '个人中心与改密', icon: UserFilled }]
  })

  return groups
})

const currentPageTitle = computed(() => (route.meta?.title as string) || '控制台')

function handleMenuClick(path: string, external?: boolean): void {
  if (external) {
    window.open(path, '_blank', 'noopener,noreferrer')
    return
  }
  if (route.path !== path) {
    void router.push(path)
  }
}

function openHistoryNotify(): void {
  notifyStore.historyDrawerVisible = true
}

/* ---------------- 隐藏实时通知测试弹窗（双击顶部通道状态标签唤出） ---------------- */
const sseTestVisible = ref(false)
const sseTestSending = ref(false)
const sseTestForm = reactive<{
  level: CornerNotifyLevel
  title: string
  content: string
  broadcast: boolean
}>({
  level: 'info',
  title: '实时通知测试',
  content: 'SSE 实时消息通道连通性测试消息。',
  broadcast: false
})

const canBroadcastSseTest = computed(() => {
  const roles = authStore.userInfo?.roleCodes || []
  return authStore.isSuperAdmin || roles.includes('sys_admin')
})

function openSseTestDialog(): void {
  sseTestForm.broadcast = false
  sseTestVisible.value = true
}

async function handleSendSseTest(): Promise<void> {
  if (!sseTestForm.title.trim() || !sseTestForm.content.trim()) {
    ElMessage.warning('请填写通知标题与测试内容')
    return
  }
  sseTestSending.value = true
  try {
    const res = await triggerSseTestNotifyApi({
      level: sseTestForm.level,
      title: sseTestForm.title.trim(),
      content: sseTestForm.content.trim(),
      broadcast: canBroadcastSseTest.value && sseTestForm.broadcast,
      sticky: false
    })
    ElMessage.success(
      res.mode === 'broadcast'
        ? `广播已下发（当前活跃连接 ${res.activeConnections}）`
        : '测试通知已推送至当前账号'
    )
  } finally {
    sseTestSending.value = false
  }
}

function handleUserCommand(cmd: string): void {
  if (cmd === 'profile') {
    void router.push('/profile')
    return
  }
  if (cmd === 'logout') {
    ElMessageBox.confirm('确定要退出当前登录账号吗？', '退出确认', {
      confirmButtonText: '确定退出',
      cancelButtonText: '取消',
      type: 'warning'
    })
      .then(async () => {
        stopSse()
        clearDynamicRoutes(router)
        await authStore.logout()
        notifyStore.clearAll()
        void router.replace('/login')
      })
      .catch(() => {})
  }
}

onMounted(() => {
  startSse(() => {
    clearDynamicRoutes(router)
    void router.replace('/login')
  })
})

onUnmounted(() => {
  stopSse()
})
</script>

<template>
  <div class="tpcm-admin-shell">
    <!-- 左侧导航栏 -->
    <aside class="tpcm-sidebar" :class="{ 'is-collapsed': sidebarCollapsed }">
      <div class="tpcm-brand" @click="handleMenuClick('/dashboard')">
        <img :src="logoUrl" alt="Logo" class="tpcm-brand-logo" />
        <span v-show="!sidebarCollapsed" class="tpcm-brand-title" :title="authStore.siteName">
          {{ authStore.siteName }}
        </span>
      </div>

      <nav class="tpcm-nav-scroll">
        <div v-for="group in visibleNavGroups" :key="group.key" class="tpcm-nav-group">
          <div v-show="!sidebarCollapsed" class="tpcm-nav-group-title">
            {{ group.title }}
          </div>
          <button
            v-for="item in group.items"
            :key="item.id"
            type="button"
            class="tpcm-nav-item"
            :class="{ 'is-active': !item.external && route.path === item.path }"
            :title="sidebarCollapsed ? item.title : ''"
            @click="handleMenuClick(item.path, item.external)"
          >
            <el-icon :size="18" class="tpcm-nav-icon">
              <component :is="item.icon" />
            </el-icon>
            <span v-show="!sidebarCollapsed" class="tpcm-nav-text">{{ item.title }}</span>
          </button>
        </div>
      </nav>
    </aside>

    <!-- 右侧顶栏与内容区 -->
    <div class="tpcm-main-container">
      <header class="tpcm-header">
        <div class="tpcm-header-left">
          <button
            type="button"
            class="tpcm-icon-btn"
            :title="sidebarCollapsed ? '展开菜单栏' : '收起菜单栏'"
            @click="toggleSidebar"
          >
            <el-icon :size="18">
              <Expand v-if="sidebarCollapsed" />
              <Fold v-else />
            </el-icon>
          </button>

          <el-breadcrumb separator="/">
            <el-breadcrumb-item>{{ authStore.siteName }}</el-breadcrumb-item>
            <el-breadcrumb-item>{{ currentPageTitle }}</el-breadcrumb-item>
          </el-breadcrumb>
        </div>

        <div class="tpcm-header-right">
          <!-- SSE 实时推送状态指示（双击唤出隐藏实时通知测试弹窗） -->
          <div
            class="tpcm-sse-pill"
            :title="sseConnected ? '实时消息通道已连接' : '实时消息通道待连接'"
            @dblclick="openSseTestDialog"
          >
            <span class="tpcm-sse-dot" :class="{ 'is-online': sseConnected }" />
            <span class="tpcm-sse-text">{{ sseConnected ? '实时通道在线' : '离线模式' }}</span>
          </div>

          <!-- 消息通知历史抽屉按钮 -->
          <button
            type="button"
            class="tpcm-action-pill"
            title="查看系统消息与预警历史"
            @click="openHistoryNotify"
          >
            <el-badge
              :value="notifyStore.unreadCount"
              :hidden="notifyStore.unreadCount === 0"
              :max="99"
            >
              <el-icon :size="17"><Bell /></el-icon>
            </el-badge>
            <span>消息</span>
          </button>

          <!-- 主题皮肤定制按钮 -->
          <button
            type="button"
            class="tpcm-action-pill"
            title="定制系统主题色与皮肤"
            @click="openThemeDrawer"
          >
            <el-icon :size="17"><Brush /></el-icon>
            <span>主题</span>
          </button>

          <!-- 当前登录用户下拉菜单 -->
          <el-dropdown trigger="click" @command="handleUserCommand">
            <div class="tpcm-user-trigger">
              <div class="tpcm-avatar">
                {{ (authStore.userInfo?.userName || '管').slice(0, 1) }}
              </div>
              <div class="tpcm-user-meta">
                <span class="tpcm-user-name">{{ authStore.userInfo?.userName || '未命名用户' }}</span>
                <span class="tpcm-user-role">
                  {{ authStore.isSuperAdmin ? '超级管理员' : authStore.userInfo?.userAccount }}
                </span>
              </div>
              <el-icon class="tpcm-caret"><ArrowDown /></el-icon>
            </div>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="profile" :icon="UserFilled">
                  个人资料与修改密码
                </el-dropdown-item>
                <el-dropdown-item divided command="logout" :icon="SwitchButton">
                  安全退出登录
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </header>

      <!-- 主路由渲染区 -->
      <main class="tpcm-content">
        <router-view v-slot="{ Component: RouteComp }">
          <component :is="RouteComp" />
        </router-view>
      </main>
    </div>

    <!-- 实时通知测试弹窗（默认隐藏，双击顶部通道状态标签唤出） -->
    <el-dialog v-model="sseTestVisible" title="实时通知测试" width="480px" destroy-on-close :close-on-click-modal="false">
      <el-form :model="sseTestForm" label-width="88px">
        <el-form-item label="通道状态">
          <el-tag :type="sseConnected ? 'success' : 'info'" size="small" effect="plain">
            {{ sseConnected ? '已连接' : '未连接' }}
          </el-tag>
        </el-form-item>
        <el-form-item label="通知级别">
          <el-radio-group v-model="sseTestForm.level">
            <el-radio value="info">普通信息</el-radio>
            <el-radio value="success">成功</el-radio>
            <el-radio value="warning">预警</el-radio>
            <el-radio value="danger">告警</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="通知标题">
          <el-input v-model="sseTestForm.title" maxlength="80" placeholder="请输入测试通知标题" />
        </el-form-item>
        <el-form-item label="通知内容">
          <el-input
            v-model="sseTestForm.content"
            type="textarea"
            :rows="3"
            maxlength="300"
            placeholder="请输入测试通知内容"
          />
        </el-form-item>
        <el-form-item v-if="canBroadcastSseTest" label="推送范围">
          <el-radio-group v-model="sseTestForm.broadcast">
            <el-radio :value="false">仅当前账号</el-radio>
            <el-radio :value="true">全站在线广播</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="sseTestVisible = false">关闭</el-button>
        <el-button type="primary" :loading="sseTestSending" @click="handleSendSseTest">
          发送测试通知
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.tpcm-admin-shell {
  display: flex;
  width: 100%;
  height: 100vh;
  overflow: hidden;
  background: var(--tpcm-bg-page);
}

.tpcm-sidebar {
  width: var(--tpcm-sidebar-width);
  background: var(--tpcm-sidebar-bg);
  border-right: 1px solid var(--tpcm-sidebar-border);
  display: flex;
  flex-direction: column;
  flex-shrink: 0;
  transition: width 0.22s ease;
  user-select: none;
}

.tpcm-sidebar.is-collapsed {
  width: var(--tpcm-sidebar-collapsed-width);
}

.tpcm-brand {
  height: var(--tpcm-header-height);
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 0 16px;
  border-bottom: 1px solid var(--tpcm-sidebar-border);
  cursor: pointer;
  overflow: hidden;
}

.tpcm-brand-logo {
  width: 30px;
  height: 30px;
  flex-shrink: 0;
}

.tpcm-brand-title {
  font-size: 15px;
  font-weight: 700;
  color: var(--tpcm-sidebar-logo-text);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.tpcm-nav-scroll {
  flex: 1;
  overflow-y: auto;
  padding: 10px 8px 18px;
}

.tpcm-nav-group {
  margin-bottom: 10px;
}

.tpcm-nav-group-title {
  padding: 6px 12px 4px;
  font-size: 11.5px;
  color: var(--tpcm-text-secondary);
  opacity: 0.85;
}

.tpcm-nav-item {
  position: relative;
  width: 100%;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  margin-bottom: 3px;
  border: none;
  border-radius: var(--tpcm-radius);
  background: transparent;
  color: var(--tpcm-sidebar-text);
  font-size: 13.5px;
  cursor: pointer;
  text-align: left;
  transition: background-color 0.18s, color 0.18s;
}

.tpcm-sidebar.is-collapsed .tpcm-nav-item {
  justify-content: center;
  padding: 10px 0;
}

.tpcm-nav-item:hover {
  background: var(--tpcm-sidebar-hover-bg);
}

.tpcm-nav-item.is-active {
  background: var(--tpcm-sidebar-active-bg);
  color: var(--tpcm-sidebar-active-text);
  font-weight: 600;
}

.tpcm-nav-item.is-active::before {
  content: '';
  position: absolute;
  left: 0;
  top: 7px;
  bottom: 7px;
  width: 3px;
  border-radius: 0 3px 3px 0;
  background: var(--tpcm-sidebar-active-indicator, transparent);
}

.tpcm-nav-icon {
  flex-shrink: 0;
}

.tpcm-nav-text {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

/* 顶部栏与内容区 */
.tpcm-main-container {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.tpcm-header {
  height: var(--tpcm-header-height);
  background: var(--tpcm-bg-header);
  border-bottom: 1px solid var(--tpcm-border-color);
  padding: 0 18px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-shrink: 0;
}

.tpcm-header-left {
  display: flex;
  align-items: center;
  gap: 12px;
}

.tpcm-icon-btn {
  width: 34px;
  height: 34px;
  border: 1px solid var(--tpcm-border-color);
  background: var(--tpcm-bg-card);
  color: var(--tpcm-text-regular);
  border-radius: var(--tpcm-radius);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
}

.tpcm-icon-btn:hover {
  color: var(--tpcm-primary);
  border-color: var(--tpcm-primary);
}

.tpcm-header-right {
  display: flex;
  align-items: center;
  gap: 10px;
}

.tpcm-sse-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 10px;
  border-radius: 999px;
  background: var(--tpcm-bg-subtle);
  border: 1px solid var(--tpcm-border-color);
  font-size: 12px;
  color: var(--tpcm-text-secondary);
  user-select: none;
}

.tpcm-sse-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #94a3b8;
}

.tpcm-sse-dot.is-online {
  background: #10b981;
}

.tpcm-action-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 34px;
  padding: 0 11px;
  border: 1px solid var(--tpcm-border-color);
  border-radius: var(--tpcm-radius);
  background: var(--tpcm-bg-card);
  color: var(--tpcm-text-regular);
  font-size: 13px;
  cursor: pointer;
}

.tpcm-action-pill:hover {
  color: var(--tpcm-primary);
  border-color: var(--tpcm-primary);
}

.tpcm-user-trigger {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 4px 8px;
  border-radius: var(--tpcm-radius);
  cursor: pointer;
}

.tpcm-user-trigger:hover {
  background: var(--tpcm-bg-subtle);
}

.tpcm-avatar {
  width: 32px;
  height: 32px;
  border-radius: 50%;
  background: var(--tpcm-primary);
  color: #ffffff;
  font-weight: 600;
  font-size: 13.5px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.tpcm-user-meta {
  display: flex;
  flex-direction: column;
  line-height: 1.25;
}

.tpcm-user-name {
  font-size: 13px;
  font-weight: 600;
  color: var(--tpcm-text-primary);
}

.tpcm-user-role {
  font-size: 11.5px;
  color: var(--tpcm-text-secondary);
}

.tpcm-caret {
  color: var(--tpcm-text-secondary);
}

.tpcm-content {
  flex: 1;
  overflow-y: auto;
  padding: 16px 18px 24px;
}

@media (max-width: 768px) {
  .tpcm-sse-pill,
  .tpcm-user-meta {
    display: none;
  }
}
</style>
