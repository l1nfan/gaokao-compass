<template>
  <div>
    <el-card v-if="!auth.isLoggedIn" class="guest-card">
      <el-result icon="info" title="游客登录"
                 sub-title="当前为游客浏览模式，登录或注册后可创建考生档案、保存志愿方案并使用智能推荐。">
        <template #extra>
          <el-button type="primary" @click="goLogin">登录</el-button>
          <el-button @click="goRegister">注册新账号</el-button>
        </template>
      </el-result>
      <div class="guest-tip">
        游客可以查询院校、专业、录取分数和一分一段数据，也可体验推荐。保存档案和管理方案需要登录。
      </div>
    </el-card>

    <template v-else>
    <el-row :gutter="16" class="profile-row">
    <el-col :xs="24" :sm="14">
      <el-card>
        <template #header>考生档案</template>
        <el-form :model="form" label-width="90px">
          <el-form-item label="姓名">
            <el-input v-model="form.realName" placeholder="请输入姓名" />
          </el-form-item>
          <el-form-item label="高考省份">
            <el-select v-model="form.province" @change="onScopeChange" placeholder="请选择省份" style="width: 100%">
              <el-option v-for="p in provinces" :key="p" :label="p" :value="p" />
            </el-select>
          </el-form-item>
          <el-form-item label="高考年份">
            <el-input-number v-model="form.examYear" @change="onScopeChange" :min="2022" :max="2030" />
          </el-form-item>
          <el-form-item label="科类">
            <el-select v-model="form.category" @change="onScopeChange" placeholder="请选择科类" style="width: 100%">
              <el-option v-for="c in categories" :key="c" :label="c" :value="c" />
            </el-select>
          </el-form-item>
          <el-form-item label="选考科目">
            <SubjectChoice v-model="form.subjectChoice" />
          </el-form-item>
          <el-form-item label="高考分数">
            <el-input-number v-model="form.score" @change="form.rankNo = null" :min="0" :max="maxScoreFor(form.province)" />
          </el-form-item>
          <el-form-item label="全省位次">
            <el-input-number v-model="form.rankNo" :min="1" />
          </el-form-item>
          <el-form-item label="目标批次">
            <el-input v-model="form.targetBatch" placeholder="如：本科批" />
          </el-form-item>
          <el-form-item>
            <el-button type="primary" :loading="saving" @click="onSave">保存档案</el-button>
          </el-form-item>
        </el-form>
      </el-card>
    </el-col>

    <el-col :xs="24" :sm="10">
      <el-card>
        <template #header>家长绑定</template>
        <p class="tip">把邀请码发给家长，家长在"绑定的考生"页面输入即可查看你的档案与志愿方案（只读）。</p>
        <div class="code-box">
          <span class="code">{{ inviteCode || '——' }}</span>
          <el-button size="small" @click="copyInviteCode">复制</el-button>
          <el-button size="small" type="warning" plain :disabled="editingAccess" @click="regenerateInviteCode">重新生成</el-button>
        </div>
        <p class="tip">重新生成后旧邀请码立即失效，已绑定的家长不受影响。</p>
        <el-table :data="parents" size="small" empty-text="暂无已绑定家长">
          <el-table-column label="已绑定家长" prop="username" min-width="105" />
          <el-table-column label="关系" prop="relation" width="62" />
          <el-table-column label="授权" width="85">
            <template #default="{ row }">
              <el-button link type="danger" :disabled="editingAccess" @click="revoke(row)">撤销绑定</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-card>

      <el-card style="margin-top: 16px">
        <template #header>账号设置</template>
        <p class="tip">用户名　{{ auth.user?.username }}</p>
        <div class="account-actions">
          <ChangeUsername />
          <el-button type="primary" plain @click="passwordVisible = true">修改密码</el-button>
        </div>
      </el-card>
    </el-col>
    </el-row>

    <el-row :gutter="16" style="margin-top: 16px">
      <el-col :span="24">
        <el-card>
          <template #header>
            家庭偏好问卷（可选，推荐时自动应用）
          </template>
          <el-alert type="info" :closable="false" show-icon
                    title="填写后，智能推荐会在未指定地域、专业或学费时应用相应偏好。推荐页可临时关闭家庭偏好。" />
          <el-form :model="form" label-width="110px" style="margin-top: 12px">
            <el-form-item label="意向省份">
              <el-select v-model="form.preferredProvinces" multiple filterable clearable
                         placeholder="可多选，如：广东、江苏、浙江" style="width: 100%">
                <el-option v-for="p in provinces" :key="p" :label="p" :value="p" />
              </el-select>
            </el-form-item>
            <el-form-item label="意向专业">
              <el-input v-model="form.preferredMajors" placeholder="多个专业用逗号分隔，如：计算机、软件工程、电子信息" />
            </el-form-item>
            <el-form-item label="意向城市">
              <el-input v-model="form.preferredCities" placeholder="可填多个城市，如广州、深圳" />
            </el-form-item>
            <el-form-item label="学费上限">
              <el-input-number v-model="form.maxTuition" :min="0" :max="1000000" :step="1000" controls-position="right" style="width: 180px" />
              <span class="tip-inline">元/年，排除已知学费超出上限的计划。学费未公布时请自行核实。</span>
            </el-form-item>
            <el-form-item label="补充说明">
              <el-input v-model="form.preferenceNote" maxlength="255" show-word-limit placeholder="如：优先省内、希望读研深造、可接受中外合作等" />
            </el-form-item>
            <el-form-item>
              <el-button type="primary" :loading="saving" @click="onSave">保存档案与偏好</el-button>
            </el-form-item>
          </el-form>
        </el-card>
      </el-col>
    </el-row>
    </template>

    <el-dialog v-model="passwordVisible" title="修改密码" width="min(420px, 95vw)" destroy-on-close>
      <ChangePassword @cancel="passwordVisible = false" />
    </el-dialog>
  </div>
</template>

<script setup>
import { provinces, useExamScope } from '../composables/useExamScope'
import SubjectChoice from '../components/SubjectChoice.vue'
import { ref, reactive, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import ChangePassword from '../components/ChangePassword.vue'
import ChangeUsername from '../components/ChangeUsername.vue'
import * as authApi from '../api/auth'
import { useAuthStore } from '../stores/auth'
import { maxScoreFor } from '../utils/score'

const router = useRouter()
const auth = useAuthStore()

const form = reactive({
  realName: '',
  province: '',
  examYear: new Date().getFullYear(),
  category: '',
  subjectChoice: '',
  score: null,
  rankNo: null,
  targetBatch: '',
  preferredProvinces: [],
  preferredMajors: '',
  preferredCities: '',
  maxTuition: null,
  preferenceNote: ''
})
const { categories } = useExamScope(form)
function onScopeChange() {
  form.rankNo = null
  form.subjectChoice = ''
  if (!categories.value.includes(form.category)) form.category = ''
}

const parents = ref([])
const editingAccess = ref(false)
async function revoke(parent) {
  try {
    await ElMessageBox.confirm(`撤销「${parent.username}」的查看权限并更新邀请码？其他家长不受影响。`,
      '撤销绑定', { type: 'warning', confirmButtonText: '确认撤销', cancelButtonText: '取消' })
  } catch {
    return
  }
  editingAccess.value = true
  try {
    inviteCode.value = await authApi.revokeParent(parent.parentUserId)
    parents.value = parents.value.filter(p => p.parentUserId !== parent.parentUserId)
    ElMessage.success('已撤销绑定并更新邀请码')
  } finally {
    editingAccess.value = false
  }
}

const inviteCode = ref('')
const saving = ref(false)
const passwordVisible = ref(false)

async function loadProfile() {
  if (!auth.isLoggedIn) {
    return
  }
  const data = await authApi.getMyProfile()
  Object.assign(form, {
    realName: data.realName ?? '',
    province: data.province ?? '',
    examYear: data.examYear ?? new Date().getFullYear(),
    category: data.category ?? '',
    subjectChoice: data.subjectChoice ?? '',
    score: data.score ?? null,
    rankNo: data.rankNo ?? null,
    targetBatch: data.targetBatch ?? '',
    preferredProvinces: (data.preferredProvinces || '').split(/[,，、]/).map((s) => s.trim()).filter(Boolean),
    preferredMajors: data.preferredMajors ?? '',
    preferredCities: data.preferredCities ?? '',
    maxTuition: data.maxTuition ?? null,
    preferenceNote: data.preferenceNote ?? ''
  })
  inviteCode.value = data.inviteCode ?? ''
}

async function copyInviteCode() {
  if (!inviteCode.value) {
    ElMessage.warning('邀请码为空，请先刷新')
    return
  }
  try {
    await navigator.clipboard.writeText(inviteCode.value)
    ElMessage.success('邀请码已复制')
  } catch (e) {
    ElMessage.warning('复制失败，请手动选择邀请码复制')
  }
}

async function regenerateInviteCode() {
  try {
    await ElMessageBox.confirm('重新生成后旧邀请码立即失效（已绑定的家长不受影响），确定重新生成吗？',
      '重新生成邀请码', { type: 'warning', confirmButtonText: '重新生成', cancelButtonText: '取消' })
  } catch (e) {
    return
  }
  editingAccess.value = true
  try {
    inviteCode.value = await authApi.refreshInviteCode()
    ElMessage.success('邀请码已更新')
  } finally {
    editingAccess.value = false
  }
}

async function onSave() {
  saving.value = true
  try {
    const payload = {
      ...form,
      examYear: form.examYear ?? null,
      score: form.score ?? null,
      rankNo: form.rankNo ?? null,
      preferredProvinces: (form.preferredProvinces || []).join(','),
      preferredMajors: form.preferredMajors || '',
      preferredCities: form.preferredCities || '',
      maxTuition: form.maxTuition ?? null,
      preferenceNote: form.preferenceNote || ''
    }
    await authApi.updateMyProfile(payload)
    ElMessage.success('档案与家庭偏好已保存')
  } finally {
    saving.value = false
  }
}

function goLogin() {
  router.push({ path: '/login', query: { redirect: '/student' } })
}

function goRegister() {
  router.push({ path: '/login', query: { tab: 'register', redirect: '/student' } })
}

onMounted(() => {
  if (auth.isLoggedIn) {
    loadProfile()
    authApi.listMyParents().then(data => { parents.value = data })
  }
})
</script>

<style scoped>
.guest-card {
  min-height: 360px;
}
.profile-row {
  row-gap: 16px;
}
.guest-tip {
  text-align: center;
  color: #909399;
  font-size: 13px;
  margin-top: -8px;
}
.tip {
  color: #606266;
  font-size: 13px;
  margin-top: 0;
  overflow-wrap: anywhere;
}
.account-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}
.account-actions .el-button {
  margin-left: 0;
}
.code-box {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
}
.code {
  font-size: 26px;
  font-weight: 500;
  letter-spacing: 4px;
  color: #409eff;
}
.tip-inline {
  color: #909399;
  font-size: 12px;
  margin-left: 8px;
}
</style>
