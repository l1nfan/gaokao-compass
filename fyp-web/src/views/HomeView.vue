<template>
  <div class="home">
    <el-card class="box">
      <template #header>
        <div class="title">高考志愿辅助填报系统 · 服务自检</div>
      </template>

      <p class="tip">通过网关检测各服务的连通性。</p>

      <el-space wrap>
        <el-button type="primary" :loading="loading" @click="checkAll">检测全部服务</el-button>
      </el-space>

      <el-table :data="results" v-loading="loading" style="margin-top: 16px" border>
        <el-table-column prop="service" label="服务" width="200" />
        <el-table-column prop="status" label="状态" width="120">
          <template #default="{ row }">
            <el-tag :type="row.ok ? 'success' : 'danger'">{{ row.ok ? '正常' : '异常' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="message" label="返回信息" />
      </el-table>
    </el-card>
  </div>
</template>

<script setup>
import { ref } from 'vue'
import http from '../api/http'

const loading = ref(false)
const results = ref([])

const services = [
  { key: 'user', name: 'user-service', url: '/user/ping' },
  { key: 'data', name: 'data-service', url: '/data/ping' },
  { key: 'analysis', name: 'analysis-service', url: '/analysis/ping' },
  { key: 'recommend', name: 'recommend-service', url: '/recommend/ping' }
]

async function checkAll() {
  loading.value = true
  const checked = []
  for (const s of services) {
    try {
      const data = await http.get(s.url)
      checked.push({ service: s.name, ok: true, message: JSON.stringify(data) })
    } catch (e) {
      checked.push({ service: s.name, ok: false, message: e.message })
    }
  }
  results.value = checked
  loading.value = false
}
</script>

<style scoped>
.home {
  padding: 40px;
  background: #f5f7fa;
  min-height: 100vh;
  box-sizing: border-box;
}
.box {
  max-width: 900px;
  margin: 0 auto;
}
.title {
  font-size: 18px;
  font-weight: 600;
}
.tip {
  color: #606266;
  margin-top: 0;
}
</style>
