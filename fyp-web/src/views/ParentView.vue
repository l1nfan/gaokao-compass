<template>
  <el-row :gutter="16" style="row-gap: 16px">
    <el-col :xs="24" :sm="10">
      <el-card>
        <template #header>绑定考生</template>
        <el-form :model="bindForm" label-width="80px">
          <el-form-item label="邀请码">
            <el-input v-model="bindForm.inviteCode" placeholder="考生页面显示的 6 位邀请码" />
          </el-form-item>
          <el-form-item label="关系">
            <el-select v-model="bindForm.relation" placeholder="请选择" style="width: 100%">
              <el-option label="父亲" value="父亲" />
              <el-option label="母亲" value="母亲" />
              <el-option label="其他" value="其他" />
            </el-select>
          </el-form-item>
          <el-form-item>
            <el-button type="primary" :loading="binding" @click="onBind">绑定</el-button>
          </el-form-item>
        </el-form>
      </el-card>
    </el-col>

    <el-col :xs="24" :sm="14">
      <el-card>
        <template #header>已绑定的考生（只读）</template>
        <el-table :data="students" border empty-text="尚未绑定考生">
          <el-table-column prop="username" label="用户名" min-width="145" show-overflow-tooltip />
          <el-table-column prop="relation" label="关系" width="80" />
          <el-table-column label="姓名" width="100">
            <template #default="{ row }">{{ row.profile?.realName || '未填写' }}</template>
          </el-table-column>
          <el-table-column label="省份 / 科类" width="160">
            <template #default="{ row }">
              {{ row.profile?.province || '—' }} / {{ row.profile?.category || '—' }}
            </template>
          </el-table-column>
          <el-table-column label="分数 / 位次" width="140">
            <template #default="{ row }">
              {{ row.profile?.score ?? '—' }} / {{ row.profile?.rankNo ?? '—' }}
            </template>
          </el-table-column>
          <el-table-column label="家庭偏好" min-width="180">
            <template #default="{ row }">
              <span v-if="row.profile?.preferredProvinces || row.profile?.preferredMajors">
                省份：{{ row.profile?.preferredProvinces || '不限' }}；专业：{{ row.profile?.preferredMajors || '不限' }}
              </span>
              <span v-else class="muted">未填写</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="90">
            <template #default="{ row }">
              <el-button link type="danger" @click="onUnbind(row.studentUserId)">解绑</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-card>
    </el-col>
  </el-row>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import * as authApi from '../api/auth'

const bindForm = reactive({ inviteCode: '', relation: '母亲' })
const students = ref([])
const binding = ref(false)

async function loadStudents() {
  students.value = await authApi.listMyStudents()
}

async function onBind() {
  if (!bindForm.inviteCode) {
    ElMessage.warning('请输入邀请码')
    return
  }
  binding.value = true
  try {
    await authApi.bindStudent({ ...bindForm })
    ElMessage.success('绑定成功')
    bindForm.inviteCode = ''
    await loadStudents()
  } finally {
    binding.value = false
  }
}

async function onUnbind(studentUserId) {
  await ElMessageBox.confirm('确定解绑该考生吗？解绑后将无法查看其档案与志愿方案。', '提示', { type: 'warning' })
  await authApi.unbindStudent(studentUserId)
  ElMessage.success('已解绑')
  await loadStudents()
}

onMounted(loadStudents)
</script>

<style scoped>
.muted {
  color: #c0c4cc;
}
</style>
