<template>
  <div class="plan-summary desc">
    <div class="summary-head">
      <div class="title-line">
        <span class="name">{{ plan.name || '—' }}</span>
        <el-tag size="small" :type="plan.status === 'CONFIRMED' ? 'success' : 'info'">
          {{ plan.status === 'CONFIRMED' ? '已确认，只读' : '草稿' }}
        </el-tag>
      </div>
      <div class="scope-line">
        {{ plan.province || '—' }} · {{ plan.examYear ?? '—' }} · {{ plan.category || '—' }}
        <span class="divider">|</span>
        {{ plan.score ?? '—' }} 分 / {{ plan.rankNo ?? '—' }} 位
        <span class="divider">|</span>
        {{ plan.itemCount ?? plan.items?.length ?? 0 }} 个志愿
      </div>
    </div>

    <div class="stat-grid">
      <div class="stat">
        <span class="stat-label">风险等级</span>
        <el-tag size="small" :type="riskTagType(plan.riskLevel)">{{ plan.riskLevel || '待评估' }}</el-tag>
      </div>
      <div class="stat">
        <span class="stat-label">平均概率</span>
        <span class="stat-value">{{ averageText(plan.probabilities) }}</span>
      </div>
      <div class="stat">
        <span class="stat-label">评估覆盖率</span>
        <span class="stat-value">{{ coverageText(plan.probabilities) }}</span>
      </div>
      <div class="stat">
        <span class="stat-label">志愿顺序</span>
        <span class="stat-value">{{ plan.orderOk == null ? '—' : orderText(plan) }}</span>
      </div>
    </div>

    <div class="layer-row">
      <el-tag type="danger" effect="plain" size="small">冲 {{ plan.gradient?.chong ?? 0 }}</el-tag>
      <el-tag type="warning" effect="plain" size="small">稳 {{ plan.gradient?.wen ?? 0 }}</el-tag>
      <el-tag type="success" effect="plain" size="small">保 {{ plan.gradient?.bao ?? 0 }}</el-tag>
      <el-tag type="info" effect="plain" size="small">待评估 {{ plan.gradient?.unknown ?? 0 }}</el-tag>
      <span v-if="plan.gradient?.schoolCount" class="concentration">
        涉及 {{ plan.gradient.schoolCount }} 所院校，最高为 {{ plan.gradient.largestSchool }}
        （{{ plan.gradient.maxSchoolCount }} 个，占 {{ plan.gradient.maxSchoolSharePercent }}%）
      </span>
    </div>

    <div class="meta-row">
      <span>
        模型 {{ plan.modelVersion || '未评估' }} · 数据 {{ plan.dataVersion || '—' }} ·
        评估时间 {{ plan.evaluatedAt ? formatDateTime(plan.evaluatedAt) : '—' }}
      </span>
      <span v-if="plan.probabilities?.note" class="note">{{ plan.probabilities.note }}</span>
    </div>
  </div>

  <div v-if="plan.gradient?.tips?.length" class="tip-box">
    <div class="tip-head">需要注意</div>
    <div v-for="(tip, i) in plan.gradient.tips" :key="i" class="tip-line">· {{ tip }}</div>
  </div>
</template>

<script setup>
import { formatDateTime } from '../utils/format'
import { riskTagType, averageText, coverageText, orderText } from '../utils/plan'

defineProps({ plan: { type: Object, required: true } })
</script>

<style scoped>
.plan-summary {
  margin-bottom: 12px;
  padding: 14px 16px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--el-fill-color-blank);
}
.summary-head {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: space-between;
  gap: 6px 18px;
}
.title-line {
  display: flex;
  align-items: center;
  gap: 8px;
}
.name {
  font-size: 16px;
  font-weight: 600;
}
.scope-line {
  color: var(--el-text-color-regular);
  font-size: 13px;
}
.divider {
  margin: 0 6px;
  color: var(--el-border-color);
}
.stat-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(190px, 1fr));
  gap: 10px 18px;
  margin-top: 14px;
}
.stat {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.stat-label {
  flex: 0 0 76px;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
.stat-value {
  font-size: 14px;
  font-weight: 500;
  overflow-wrap: anywhere;
}
.layer-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 12px;
}
.concentration {
  margin-left: 4px;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
.meta-row {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 16px;
  margin-top: 10px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 1.5;
}
.note {
  flex: 1 1 100%;
}
.tip-box {
  margin-bottom: 12px;
  padding: 8px 12px;
  border: 1px solid #faecd8;
  border-left: 3px solid #e6a23c;
  border-radius: 4px;
  background: #fdf6ec;
  font-size: 13px;
  line-height: 1.6;
  color: #8a5a12;
}
.tip-head {
  font-weight: 600;
}
.tip-line {
  margin-top: 2px;
}
</style>
