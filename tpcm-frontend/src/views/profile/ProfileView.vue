<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { changePasswordApi, ensureServerSm2PublicKey, updateProfileApi } from '@/api/auth'
import { useAuthStore } from '@/stores/auth'
import { encryptPasswordWithSm2, STRONG_PASSWORD_TIP, validateStrongPassword } from '@/utils/crypto'
import { createOptionalRule, isEmail, isMobile } from '@/utils/validate'

/**
 * 个人中心与口令安全修改页
 * 核心能力：
 * 1. 基本个人资料维护（姓名、手机号、邮箱）；
 * 2. 国密 SM2 加密修改个人登录密码；
 * 3. 兼容首次登录/重置后/密码超出周期的“强制改密受限模式”（?force=1 或 ?forcePwd=1），
 *    在顶部展示醒目的安全提示横幅，改密成功后立即解除受限态并允许进入系统。
 */

const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()

/** 是否处于强制要求修改密码状态 */
const isForcePasswordChange = computed(
  () =>
    authStore.passwordChangeRequired ||
    route.query.force === '1' ||
    route.query.forcePwd === '1'
)

const activeTab = ref<'profile' | 'password'>(isForcePasswordChange.value ? 'password' : 'profile')

watch(isForcePasswordChange, (forced) => {
  if (forced) {
    activeTab.value = 'password'
  }
})

/* ---------------- 基本资料表单 ---------------- */
const profileFormRef = ref<FormInstance>()
const profileSaving = ref(false)
const profileForm = reactive({
  userName: '',
  phoneNumber: '',
  emailAddress: '',
  avatarUrl: ''
})

const profileRules: FormRules = {
  userName: [{ required: true, message: '用户姓名不能为空', trigger: 'blur' }],
  phoneNumber: [createOptionalRule(isMobile, '请输入正确的 11 位中国大陆手机号')],
  emailAddress: [createOptionalRule(isEmail, '请输入正确的电子邮箱地址')]
}

function syncFromStore(): void {
  const info = authStore.userInfo
  if (info) {
    profileForm.userName = info.userName || ''
    profileForm.phoneNumber = info.phoneNumber || ''
    profileForm.emailAddress = info.emailAddress || ''
    profileForm.avatarUrl = info.avatarUrl || ''
  }
}

async function handleSaveProfile(): Promise<void> {
  if (!profileFormRef.value) return
  const valid = await profileFormRef.value.validate().catch(() => false)
  if (!valid) return

  profileSaving.value = true
  try {
    await updateProfileApi({
      userName: profileForm.userName.trim(),
      phoneNumber: profileForm.phoneNumber.trim(),
      emailAddress: profileForm.emailAddress.trim(),
      avatarUrl: profileForm.avatarUrl.trim()
    })
    await authStore.fetchCurrentUser()
    ElMessage.success('个人基本资料保存成功')
  } finally {
    profileSaving.value = false
  }
}

/* ---------------- 修改密码表单 ---------------- */
const pwdFormRef = ref<FormInstance>()
const pwdSaving = ref(false)
const pwdForm = reactive({
  oldPassword: '',
  newPassword: '',
  confirmPassword: ''
})

const pwdRules: FormRules = {
  oldPassword: [{ required: true, message: '请输入当前原密码', trigger: 'blur' }],
  newPassword: [
    { required: true, message: '请输入新密码', trigger: 'blur' },
    {
      validator: (_rule, value: string, callback) => {
        if (!value) {
          callback()
          return
        }
        const err = validateStrongPassword(value, authStore.userInfo?.userAccount)
        if (err) {
          callback(new Error(err))
          return
        }
        if (value === pwdForm.oldPassword) {
          callback(new Error('新密码不能与原密码完全相同'))
          return
        }
        callback()
      },
      trigger: 'blur'
    }
  ],
  confirmPassword: [
    { required: true, message: '请再次输入确认新密码', trigger: 'blur' },
    {
      validator: (_rule, value: string, callback) => {
        if (value !== pwdForm.newPassword) {
          callback(new Error('两次输入的新密码不一致'))
        } else {
          callback()
        }
      },
      trigger: 'blur'
    }
  ]
}

async function handleChangePassword(): Promise<void> {
  if (!pwdFormRef.value) return
  const valid = await pwdFormRef.value.validate().catch(() => false)
  if (!valid) return

  pwdSaving.value = true
  try {
    const pubKey = await ensureServerSm2PublicKey()
    let oldPasswordCipher = ''
    let newPasswordCipher = ''
    try {
      oldPasswordCipher = encryptPasswordWithSm2(pwdForm.oldPassword, pubKey)
      newPasswordCipher = encryptPasswordWithSm2(pwdForm.newPassword, pubKey)
    } catch (cryptoErr: unknown) {
      ElMessage.error((cryptoErr as Error)?.message || '密码加密处理失败，请刷新页面后重试')
      return
    }

    await changePasswordApi({
      oldPasswordCipher,
      newPasswordCipher
    })

    const wasForced = isForcePasswordChange.value
    authStore.markPasswordChanged()
    pwdForm.oldPassword = ''
    pwdForm.newPassword = ''
    pwdForm.confirmPassword = ''

    ElMessage.success('登录密码修改成功')
    if (wasForced) {
      await router.replace('/dashboard')
    }
  } finally {
    pwdSaving.value = false
  }
}

onMounted(() => {
  syncFromStore()
})
</script>

<template>
  <div class="tpcm-page">
    <!-- 强制改密引导横幅 -->
    <el-alert
      v-if="isForcePasswordChange"
      title="安全合规提醒：您的账号处于首次登录、管理员已重置密码或密码已超出有效周期状态，请先完成新密码设置后再访问其他业务功能。"
      type="warning"
      show-icon
      :closable="false"
    />

    <el-row :gutter="14">
      <!-- 左侧个人身份摘要卡片 -->
      <el-col :xs="24" :md="8">
        <div class="tpcm-card">
          <div class="tpcm-profile-header">
            <div class="tpcm-profile-avatar">
              {{ (authStore.userInfo?.userName || '用').slice(0, 1) }}
            </div>
            <h3 class="tpcm-profile-name">{{ authStore.userInfo?.userName || '-' }}</h3>
            <span class="tpcm-section-desc">登录账号：{{ authStore.userInfo?.userAccount }}</span>
          </div>

          <el-descriptions :column="1" border size="small" style="margin-top: 16px">
            <el-descriptions-item label="用户编号">
              <span class="tpcm-mono">{{ authStore.userInfo?.userId || '-' }}</span>
            </el-descriptions-item>
            <el-descriptions-item label="联系电话">
              {{ authStore.userInfo?.phoneNumber || '未填写' }}
            </el-descriptions-item>
            <el-descriptions-item label="电子邮箱">
              {{ authStore.userInfo?.emailAddress || '未填写' }}
            </el-descriptions-item>
            <el-descriptions-item label="所属角色">
              <template
                v-if="(authStore.userInfo?.roleNames?.length || authStore.userInfo?.roleCodes?.length)"
              >
                <el-tag
                  v-for="roleLabel in authStore.userInfo?.roleNames?.length
                    ? authStore.userInfo.roleNames
                    : authStore.userInfo?.roleCodes || []"
                  :key="roleLabel"
                  size="small"
                  style="margin-right: 4px"
                >
                  {{ roleLabel }}
                </el-tag>
              </template>
              <span v-else>暂未分配角色</span>
            </el-descriptions-item>
          </el-descriptions>
        </div>
      </el-col>

      <!-- 右侧基本资料与安全改密选项卡 -->
      <el-col :xs="24" :md="16">
        <div class="tpcm-card">
          <el-tabs v-model="activeTab">
            <el-tab-pane
              label="基本个人资料"
              name="profile"
              :disabled="isForcePasswordChange"
            >
              <el-form
                ref="profileFormRef"
                :model="profileForm"
                :rules="profileRules"
                label-width="100px"
                style="max-width: 520px; margin-top: 12px"
              >
                <el-form-item label="用户姓名" prop="userName">
                  <el-input v-model="profileForm.userName" maxlength="64" clearable />
                </el-form-item>
                <el-form-item label="手机号码" prop="phoneNumber">
                  <el-input v-model="profileForm.phoneNumber" maxlength="20" clearable />
                </el-form-item>
                <el-form-item label="电子邮箱" prop="emailAddress">
                  <el-input v-model="profileForm.emailAddress" maxlength="80" clearable />
                </el-form-item>
                <el-form-item>
                  <el-button type="primary" :loading="profileSaving" @click="handleSaveProfile">
                    保存基本资料
                  </el-button>
                </el-form-item>
              </el-form>
            </el-tab-pane>

            <el-tab-pane label="修改登录密码" name="password">
              <el-form
                ref="pwdFormRef"
                :model="pwdForm"
                :rules="pwdRules"
                label-width="110px"
                style="max-width: 520px; margin-top: 12px"
              >
                <el-form-item label="当前原密码" prop="oldPassword">
                  <el-input
                    v-model="pwdForm.oldPassword"
                    type="password"
                    show-password
                    autocomplete="current-password"
                    maxlength="32"
                    placeholder="请输入当前正在使用的原密码"
                  />
                </el-form-item>

                <el-form-item label="设置新密码" prop="newPassword">
                  <el-input
                    v-model="pwdForm.newPassword"
                    type="password"
                    show-password
                    autocomplete="new-password"
                    maxlength="32"
                    :placeholder="STRONG_PASSWORD_TIP"
                  />
                  <div class="tpcm-form-tip">
                    修改密码后将立即生效，下次登录请使用新密码。
                  </div>
                </el-form-item>

                <el-form-item label="确认新密码" prop="confirmPassword">
                  <el-input
                    v-model="pwdForm.confirmPassword"
                    type="password"
                    show-password
                    autocomplete="new-password"
                    maxlength="32"
                    placeholder="请再次输入新密码"
                  />
                </el-form-item>

                <el-form-item>
                  <el-button type="primary" :loading="pwdSaving" @click="handleChangePassword">
                    确认修改密码
                  </el-button>
                </el-form-item>
              </el-form>
            </el-tab-pane>
          </el-tabs>
        </div>
      </el-col>
    </el-row>
  </div>
</template>

<style scoped>
.tpcm-profile-header {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 12px 0 4px;
}

.tpcm-profile-avatar {
  width: 64px;
  height: 64px;
  border-radius: 50%;
  background: var(--tpcm-primary);
  color: #ffffff;
  font-size: 26px;
  font-weight: 700;
  display: flex;
  align-items: center;
  justify-content: center;
  margin-bottom: 10px;
}

.tpcm-profile-name {
  margin: 0 0 4px;
  font-size: 17px;
  font-weight: 700;
  color: var(--tpcm-text-primary);
}
</style>
