<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { Brush, Key, Lock, Refresh, User } from '@element-plus/icons-vue'
import { getCaptchaApi } from '@/api/auth'
import { useAuthStore } from '@/stores/auth'
import { useCornerNotify } from '@/composables/useCornerNotify'
import { useTheme } from '@/composables/useTheme'
import logoUrl from '@/assets/logo.svg'

/**
 * 系统安全登录页
 * 安全流程：
 * 1. 页面加载即拉取算术图形验证码与服务端动态国密 SM2 公钥；
 * 2. 提交时自动拼接毫秒时间戳并使用 SM2（C1C3C2 模式）加密口令，网络全程无明文密码；
 * 3. 登录成功后：
 *    - 若后端返回 passwordExpireWarnDays != null，自动在右下角弹出常驻黄色预警卡片引导改密；
 *    - 若后端返回 passwordChangeRequired === true，强制跳转 /profile?forcePwd=1 完成改密后才允许进入业务页。
 */

const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()
const { notifyWarning } = useCornerNotify()
const { openThemeDrawer } = useTheme()

const formRef = ref<FormInstance>()
const submitting = ref(false)
const captchaLoading = ref(false)
const captchaImage = ref('')
const sm2PublicKey = ref('')

const isDev = import.meta.env.DEV

const loginForm = reactive({
  userAccount: isDev ? 'admin' : '',
  plainPassword: '',
  captchaKey: '',
  captchaCode: ''
})

const rules: FormRules = {
  userAccount: [{ required: true, message: '请输入登录账号', trigger: 'blur' }],
  plainPassword: [{ required: true, message: '请输入登录密码', trigger: 'blur' }],
  captchaCode: [{ required: true, message: '请输入算术计算结果', trigger: 'blur' }]
}

/** 兼容后端返回带前缀或纯 Base64 的验证码图片 */
const formattedCaptchaSrc = computed(() => {
  if (!captchaImage.value) return ''
  return captchaImage.value.startsWith('data:image')
    ? captchaImage.value
    : `data:image/png;base64,${captchaImage.value}`
})

async function loadCaptcha(): Promise<void> {
  if (captchaLoading.value) return
  captchaLoading.value = true
  try {
    const res = await getCaptchaApi()
    loginForm.captchaKey = res.captchaKey
    captchaImage.value = res.imageBase64
    sm2PublicKey.value = res.sm2PublicKey
    if (res.siteName) {
      authStore.setPublicSiteName(res.siteName)
      document.title = `账号安全登录 - ${res.siteName}`
    }
  } catch {
    loginForm.captchaKey = ''
    captchaImage.value = ''
  } finally {
    captchaLoading.value = false
  }
}

function quickFillDemo(account: string, pwd: string): void {
  loginForm.userAccount = account
  loginForm.plainPassword = pwd
}

async function handleLogin(): Promise<void> {
  if (submitting.value || !formRef.value) return
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return

  if (!loginForm.captchaKey) {
    ElMessage.warning('正在获取图形验证码，请稍候重试')
    await loadCaptcha()
    return
  }

  submitting.value = true
  try {
    const result = await authStore.loginWithAccount({
      userAccount: loginForm.userAccount,
      plainPassword: loginForm.plainPassword,
      captchaKey: loginForm.captchaKey,
      captchaCode: loginForm.captchaCode,
      sm2PublicKey: sm2PublicKey.value
    })

    // 若进入密码临期预警窗口，弹出右下角常驻提醒卡片
    if (result.passwordExpireWarnDays !== null && result.passwordExpireWarnDays !== undefined) {
      notifyWarning(
        '密码即将到期提醒',
        `您的登录密码将在 ${result.passwordExpireWarnDays} 天后到期，为避免影响日常工作，建议尽快更新密码。`,
        {
          sticky: true,
          actionRoute: '/profile',
          actionText: '立即修改密码'
        }
      )
    }

    // 若首次登录、重置后或密码已超期，强制引导前往个人中心改密
    if (result.passwordChangeRequired) {
      ElMessage.warning('为保障账号安全，请先修改初始密码或超期密码')
      await router.replace({ path: '/profile', query: { forcePwd: '1' } })
      return
    }

    ElMessage.success('登录成功，欢迎回来')
    const rawRedirect = typeof route.query.redirect === 'string' ? route.query.redirect.trim() : ''
    const safeRedirect =
      rawRedirect.startsWith('/') && !rawRedirect.startsWith('//') ? rawRedirect : '/dashboard'
    await router.replace(safeRedirect)
  } catch (err: unknown) {
    // 非 Axios 接口异常（如本地 SM2 加密失败）补充友好提示
    if (err instanceof Error && err.message.includes('SM2')) {
      ElMessage.error(err.message)
    }
    // 登录失败后一次性验证码已作废，自动刷新验证码
    loginForm.captchaCode = ''
    await loadCaptcha()
  } finally {
    submitting.value = false
  }
}

onMounted(() => {
  void loadCaptcha()
})
</script>

<template>
  <div class="tpcm-login-page">
    <!-- 右上角提供主题换肤快捷按钮，方便登录页也可切换深浅皮肤 -->
    <button type="button" class="tpcm-login-theme-btn" @click="openThemeDrawer">
      <el-icon><Brush /></el-icon>
      <span>界面主题</span>
    </button>

    <div class="tpcm-login-card">
      <div class="tpcm-login-header">
        <img :src="logoUrl" alt="Logo" class="tpcm-login-logo" />
        <div>
          <h1 class="tpcm-login-title">{{ authStore.siteName }}</h1>
          <p class="tpcm-login-subtitle">欢迎登录可信管理平台</p>
        </div>
      </div>

      <el-form
        ref="formRef"
        :model="loginForm"
        :rules="rules"
        size="large"
        label-position="top"
        @keyup.enter="handleLogin"
      >
        <el-form-item label="登录账号" prop="userAccount">
          <el-input
            v-model="loginForm.userAccount"
            placeholder="请输入登录账号"
            :prefix-icon="User"
            clearable
          />
        </el-form-item>

        <el-form-item label="登录密码" prop="plainPassword">
          <el-input
            v-model="loginForm.plainPassword"
            type="password"
            show-password
            placeholder="请输入登录密码"
            :prefix-icon="Lock"
          />
        </el-form-item>

        <el-form-item label="验证码" prop="captchaCode">
          <div class="tpcm-captcha-row">
            <el-input
              v-model="loginForm.captchaCode"
              placeholder="请输入右侧算式结果"
              :prefix-icon="Key"
              clearable
            />
            <div
              class="tpcm-captcha-box"
              title="点击刷新算术验证码"
              @click="loadCaptcha"
            >
              <img
                v-if="formattedCaptchaSrc"
                :src="formattedCaptchaSrc"
                alt="算术验证码"
                class="tpcm-captcha-img"
              />
              <span v-else class="tpcm-captcha-empty">
                <el-icon :class="{ 'is-loading': captchaLoading }"><Refresh /></el-icon>
                点击获取
              </span>
            </div>
          </div>
        </el-form-item>

        <el-button
          type="primary"
          size="large"
          class="tpcm-login-submit"
          :loading="submitting"
          :disabled="submitting"
          @click="handleLogin"
        >
          {{ submitting ? '正在验证登录...' : '登录' }}
        </el-button>
      </el-form>

      <!-- 仅开发环境显示默认内置账号快捷填入，生产构建自动剔除 -->
      <div v-if="isDev" class="tpcm-demo-box">
        <div class="tpcm-demo-title">内置初始账号（初始密码 Trust@14723，首次登录强制改密）：</div>
        <div class="tpcm-demo-btns">
          <el-button size="small" plain @click="quickFillDemo('admin', 'Trust@14723')">
            超管：admin
          </el-button>
          <el-button size="small" plain @click="quickFillDemo('sysadmin', 'Trust@14723')">
            系统管理员：sysadmin
          </el-button>
          <el-button size="small" plain @click="quickFillDemo('secadmin', 'Trust@14723')">
            安全保密员：secadmin
          </el-button>
          <el-button size="small" plain @click="quickFillDemo('audadmin', 'Trust@14723')">
            安全审计员：audadmin
          </el-button>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.tpcm-login-page {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
  background: linear-gradient(135deg, var(--tpcm-bg-page) 0%, var(--el-color-primary-light-9) 100%);
  position: relative;
}

.tpcm-login-theme-btn {
  position: absolute;
  top: 20px;
  right: 24px;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 7px 14px;
  border-radius: var(--tpcm-radius);
  border: 1px solid var(--tpcm-border-color);
  background: var(--tpcm-bg-card);
  color: var(--tpcm-text-regular);
  cursor: pointer;
  font-size: 13px;
}

.tpcm-login-theme-btn:hover {
  border-color: var(--tpcm-primary);
  color: var(--tpcm-primary);
}

.tpcm-login-card {
  width: 430px;
  max-width: 100%;
  background: var(--tpcm-bg-card);
  border: 1px solid var(--tpcm-border-color);
  border-radius: var(--tpcm-radius);
  box-shadow: var(--tpcm-shadow-float);
  padding: 32px 30px 26px;
}

.tpcm-login-header {
  display: flex;
  align-items: center;
  gap: 14px;
  margin-bottom: 24px;
}

.tpcm-login-logo {
  width: 44px;
  height: 44px;
  flex-shrink: 0;
}

.tpcm-login-title {
  margin: 0;
  font-size: 20px;
  font-weight: 700;
  color: var(--tpcm-text-primary);
}

.tpcm-login-subtitle {
  margin: 4px 0 0;
  font-size: 12.5px;
  color: var(--tpcm-text-secondary);
}

.tpcm-captcha-row {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
}

.tpcm-captcha-box {
  width: 136px;
  height: 40px;
  border: 1px solid var(--tpcm-border-color);
  border-radius: var(--tpcm-radius);
  background: var(--tpcm-bg-subtle);
  overflow: hidden;
  cursor: pointer;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
}

.tpcm-captcha-img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.tpcm-captcha-empty {
  font-size: 12px;
  color: var(--tpcm-text-secondary);
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.tpcm-login-submit {
  width: 100%;
  margin-top: 6px;
  font-weight: 600;
}

.tpcm-demo-box {
  margin-top: 20px;
  padding-top: 14px;
  border-top: 1px dashed var(--tpcm-border-color);
}

.tpcm-demo-title {
  font-size: 12px;
  color: var(--tpcm-text-secondary);
  margin-bottom: 8px;
}

.tpcm-demo-btns {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
</style>
