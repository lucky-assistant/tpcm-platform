<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { Check } from '@element-plus/icons-vue'
import { getSecurityPolicyApi, updateSecurityPolicyApi } from '@/api/config'
import { useAuthStore } from '@/stores/auth'
import { STRONG_PASSWORD_TIP, validateStrongPassword } from '@/utils/crypto'
import type { SecurityPolicyDTO } from '@/types/api'

/**
 * 安全策略与系统参数配置页面
 * 说明：仅展示后端已接入并带校验规则的可视化安全与平台配置表单，
 * 不向普通管理界面暴露底层原始 Key-Value 键值表，避免误改内部系统键（如版本号）。
 */

const authStore = useAuthStore()

const policyLoading = ref(false)
const policySaving = ref(false)
const policyFormRef = ref<FormInstance>()

const policyForm = reactive<SecurityPolicyDTO>({
  passwordCycleDays: 90,
  passwordWarnDays: 7,
  passwordMaxRetryCount: 5,
  passwordLockMinutes: 15,
  tokenExpireMinutes: 30,
  tokenAbsoluteExpireMinutes: 720,
  tokenIdleRenewal: true,
  tokenSingleLogin: false,
  siteName: '可信管理平台',
  defaultInitPassword: 'Trust@14723'
})

const policyRules: FormRules = {
  passwordCycleDays: [{ required: true, message: '密码口令有效周期不能为空', trigger: 'change' }],
  passwordWarnDays: [
    { required: true, message: '密码临期预警天数不能为空', trigger: 'change' },
    {
      validator: (_rule, value: number, callback) => {
        if (policyForm.passwordCycleDays > 0 && value >= policyForm.passwordCycleDays) {
          callback(new Error('临期预警天数必须小于密码有效周期天数'))
          return
        }
        callback()
      },
      trigger: 'change'
    }
  ],
  passwordMaxRetryCount: [{ required: true, message: '连续输错锁定次数不能为空', trigger: 'change' }],
  passwordLockMinutes: [{ required: true, message: '自动锁定时长不能为空', trigger: 'change' }],
  tokenExpireMinutes: [{ required: true, message: '单 Token 空闲有效时长不能为空', trigger: 'change' }],
  tokenAbsoluteExpireMinutes: [
    { required: true, message: '绝对最大在线时长不能为空', trigger: 'change' },
    {
      validator: (_rule, value: number, callback) => {
        if (value > 0 && value < policyForm.tokenExpireMinutes) {
          callback(new Error('绝对最大在线时长（非 0 时）不能小于空闲有效时长'))
          return
        }
        callback()
      },
      trigger: 'change'
    }
  ],
  siteName: [{ required: true, message: '系统平台展示名称不能为空', trigger: 'blur' }],
  defaultInitPassword: [
    { required: true, message: '新建用户默认初始密码不能为空', trigger: 'blur' },
    {
      validator: (_rule, value: string, callback) => {
        const err = validateStrongPassword(value)
        callback(err ? new Error(err) : undefined)
      },
      trigger: 'blur'
    }
  ]
}

async function loadSecurityPolicy(): Promise<void> {
  policyLoading.value = true
  try {
    const policy = await getSecurityPolicyApi()
    if (policy) {
      Object.assign(policyForm, policy)
    }
  } finally {
    policyLoading.value = false
  }
}

async function handleSaveSecurityPolicy(): Promise<void> {
  if (!policyFormRef.value) return
  const valid = await policyFormRef.value.validate().catch(() => false)
  if (!valid) return

  const payload: SecurityPolicyDTO = {
    ...policyForm,
    siteName: policyForm.siteName.trim()
  }
  policySaving.value = true
  try {
    await updateSecurityPolicyApi(payload)
    Object.assign(policyForm, payload)
    ElMessage.success('系统安全与会话策略已保存生效')
    // 后置刷新（同步左上角站名与表单回显）独立容错，避免写入已成功却因刷新抖动误报失败
    try {
      await authStore.fetchCurrentUser()
      await loadSecurityPolicy()
    } catch {
      // 忽略后置刷新异常，写入已成功且本地表单为最新提交值
    }
  } catch {
    // 接口错误已由全局拦截器提示
  } finally {
    policySaving.value = false
  }
}

onMounted(() => {
  void loadSecurityPolicy()
})
</script>

<template>
  <div class="tpcm-page">
    <div v-loading="policyLoading" class="tpcm-card">
      <div class="tpcm-toolbar" style="margin-bottom: 18px">
        <div class="tpcm-config-header">
          <h3 class="tpcm-section-title">安全配置</h3>
          <p class="tpcm-config-subtitle">
            统一配置平台口令合规、登录锁定、会话有效期与基础展示参数，保存后立即生效
          </p>
        </div>
        <div class="tpcm-toolbar-right">
          <el-button
            v-perm="'sys:config:update'"
            type="primary"
            :icon="Check"
            :loading="policySaving"
            @click="handleSaveSecurityPolicy"
          >
            保存安全策略配置
          </el-button>
        </div>
      </div>

      <el-form ref="policyFormRef" :model="policyForm" :rules="policyRules" label-width="148px">
        <!-- 第一行：密码周期 + 登录锁定 -->
        <el-row :gutter="16">
          <el-col :xs="24" :lg="12" class="tpcm-grid-col">
            <div class="tpcm-policy-box">
              <div class="tpcm-policy-group-title">一、密码定期更换与到期提醒</div>
              <el-form-item label="密码口令有效周期" prop="passwordCycleDays">
                <div class="tpcm-inline-field">
                  <el-input-number
                    v-model="policyForm.passwordCycleDays"
                    :min="0"
                    :max="3650"
                    :step="30"
                  />
                  <span class="tpcm-unit-label">天</span>
                  <span class="tpcm-inline-hint">定期强制更换口令，设为 0 表示永不过期</span>
                </div>
              </el-form-item>

              <el-form-item label="密码临期提前预警" prop="passwordWarnDays">
                <div class="tpcm-inline-field">
                  <el-input-number v-model="policyForm.passwordWarnDays" :min="1" :max="90" />
                  <span class="tpcm-unit-label">天</span>
                  <span class="tpcm-inline-hint">到期前登录时向用户发出修改提醒</span>
                </div>
              </el-form-item>
            </div>
          </el-col>

          <el-col :xs="24" :lg="12" class="tpcm-grid-col">
            <div class="tpcm-policy-box">
              <div class="tpcm-policy-group-title">二、密码错误锁定策略</div>
              <el-form-item label="连续输错触发锁定" prop="passwordMaxRetryCount">
                <div class="tpcm-inline-field">
                  <el-input-number v-model="policyForm.passwordMaxRetryCount" :min="2" :max="20" />
                  <span class="tpcm-unit-label">次</span>
                  <span class="tpcm-inline-hint">同一账号连续输错达到次数后自动锁定</span>
                </div>
              </el-form-item>

              <el-form-item label="自动锁定持续时长" prop="passwordLockMinutes">
                <div class="tpcm-inline-field">
                  <el-input-number
                    v-model="policyForm.passwordLockMinutes"
                    :min="1"
                    :max="1440"
                    :step="5"
                  />
                  <span class="tpcm-unit-label">分钟</span>
                  <span class="tpcm-inline-hint">锁定期满自动解除，期间可由管理员手动解锁</span>
                </div>
              </el-form-item>
            </div>
          </el-col>
        </el-row>

        <!-- 第二行：会话控制 + 平台基础参数 -->
        <el-row :gutter="16" style="margin-top: 16px">
          <el-col :xs="24" :lg="12" class="tpcm-grid-col">
            <div class="tpcm-policy-box">
              <div class="tpcm-policy-group-title">三、会话有效期与登录控制</div>
              <el-form-item label="空闲有效时长" prop="tokenExpireMinutes">
                <div class="tpcm-inline-field">
                  <el-input-number
                    v-model="policyForm.tokenExpireMinutes"
                    :min="5"
                    :max="10080"
                    :step="15"
                  />
                  <span class="tpcm-unit-label">分钟</span>
                  <span class="tpcm-inline-hint">无操作超过该时长后会话自动失效</span>
                </div>
              </el-form-item>

              <el-form-item label="绝对最大在线时长" prop="tokenAbsoluteExpireMinutes">
                <div class="tpcm-inline-field">
                  <el-input-number
                    v-model="policyForm.tokenAbsoluteExpireMinutes"
                    :min="0"
                    :max="43200"
                    :step="60"
                  />
                  <span class="tpcm-unit-label">分钟</span>
                  <span class="tpcm-inline-hint">单次登录最长保持时间，设为 0 表示不限制</span>
                </div>
              </el-form-item>

              <el-form-item label="活跃操作自动顺延">
                <div class="tpcm-inline-field tpcm-switch-row">
                  <el-switch
                    v-model="policyForm.tokenIdleRenewal"
                    active-text="开启顺延"
                    inactive-text="固定过期"
                  />
                  <span class="tpcm-inline-hint">开启后操作期间自动续期空闲时长</span>
                </div>
              </el-form-item>

              <el-form-item label="同账号单处登录互踢">
                <div class="tpcm-inline-field tpcm-switch-row">
                  <el-switch
                    v-model="policyForm.tokenSingleLogin"
                    active-text="单处互踢"
                    inactive-text="允许多端"
                  />
                  <span class="tpcm-inline-hint">开启后新登录会自动下线旧会话</span>
                </div>
              </el-form-item>
            </div>
          </el-col>

          <el-col :xs="24" :lg="12" class="tpcm-grid-col">
            <div class="tpcm-policy-box">
              <div class="tpcm-policy-group-title">四、平台基础参数</div>
              <el-form-item label="系统平台展示名称" prop="siteName">
                <el-input
                  v-model="policyForm.siteName"
                  class="tpcm-text-input"
                  maxlength="40"
                  clearable
                />
                <div class="tpcm-form-tip">展示于登录页、侧边栏顶部及浏览器标题。</div>
              </el-form-item>

              <el-form-item label="新建用户默认密码" prop="defaultInitPassword">
                <el-input
                  v-model="policyForm.defaultInitPassword"
                  class="tpcm-text-input"
                  type="password"
                  show-password
                  maxlength="32"
                  :placeholder="STRONG_PASSWORD_TIP"
                />
                <div class="tpcm-form-tip">
                  创建新账号或重置密码时生效；{{ STRONG_PASSWORD_TIP }}
                </div>
              </el-form-item>
            </div>
          </el-col>
        </el-row>
      </el-form>
    </div>
  </div>
</template>

<style scoped>
.tpcm-config-header {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.tpcm-config-subtitle {
  margin: 0;
  font-size: 13px;
  color: var(--tpcm-text-secondary);
}

.tpcm-grid-col {
  display: flex;
  margin-bottom: 0;
}

@media (max-width: 1199px) {
  .tpcm-grid-col + .tpcm-grid-col {
    margin-top: 16px;
  }
}

.tpcm-policy-box {
  width: 100%;
  padding: 16px 20px 6px;
  border: 1px solid var(--tpcm-border-color);
  border-radius: var(--tpcm-radius);
  background: var(--tpcm-bg-subtle);
}

.tpcm-policy-group-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--tpcm-text-primary);
  margin-bottom: 16px;
  padding-bottom: 8px;
  border-bottom: 1px dashed var(--tpcm-border-color);
}

.tpcm-inline-field {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 10px;
  width: 100%;
}

.tpcm-inline-field :deep(.el-input-number) {
  width: 136px;
  flex-shrink: 0;
}

.tpcm-switch-row {
  min-height: 32px;
}

.tpcm-switch-row :deep(.el-switch__label) {
  white-space: nowrap;
}

.tpcm-unit-label {
  color: var(--tpcm-text-regular);
  white-space: nowrap;
}

.tpcm-inline-hint {
  font-size: 12px;
  line-height: 1.4;
  color: var(--tpcm-text-secondary);
}

.tpcm-text-input {
  width: 100%;
  max-width: 380px;
}
</style>
