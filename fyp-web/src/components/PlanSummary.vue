<template>
  <el-descriptions :column="3" border class="desc">
    <el-descriptions-item label="方案名称">{{ plan.name || '—' }}</el-descriptions-item>
    <el-descriptions-item label="状态">{{ plan.status === 'CONFIRMED' ? '已模拟确认，只读' : '草稿' }}</el-descriptions-item>
    <el-descriptions-item label="省份 / 年份 / 科类">
      {{ plan.province || '—' }} / {{ plan.examYear ?? '—' }} / {{ plan.category || '—' }}
    </el-descriptions-item>
    <el-descriptions-item label="分数 / 位次">{{ plan.score ?? '—' }} 分 / {{ plan.rankNo ?? '—' }} 位</el-descriptions-item>
    <el-descriptions-item label="志愿数量">{{ plan.itemCount ?? plan.items?.length ?? 0 }} 个</el-descriptions-item>
    <el-descriptions-item label="风险等级">
      <el-tag size="small" :type="riskTagType(plan.riskLevel)">{{ plan.riskLevel || '待评估' }}</el-tag>
    </el-descriptions-item>
    <el-descriptions-item label="已评志愿平均概率">{{ averageText(plan.probabilities) }}</el-descriptions-item>
    <el-descriptions-item label="评估覆盖率">{{ coverageText(plan.probabilities) }}</el-descriptions-item>
    <el-descriptions-item label="志愿顺序" v-if="plan.orderOk != null">
      {{ orderText(plan) }}
    </el-descriptions-item>
    <el-descriptions-item label="冲 / 稳 / 保" :span="3">
      <el-space wrap>
        <el-tag type="danger" effect="plain" size="small">冲 {{ plan.gradient?.chong ?? 0 }}</el-tag>
        <el-tag type="warning" effect="plain" size="small">稳 {{ plan.gradient?.wen ?? 0 }}</el-tag>
        <el-tag type="success" effect="plain" size="small">保 {{ plan.gradient?.bao ?? 0 }}</el-tag>
        <el-tag type="info" effect="plain" size="small">待评估 {{ plan.gradient?.unknown ?? 0 }}</el-tag>
      </el-space>
    </el-descriptions-item>
    <el-descriptions-item v-if="plan.gradient?.schoolCount" label="院校集中度" :span="3">
      涉及 {{ plan.gradient.schoolCount }} 所院校，占比最高为 {{ plan.gradient.largestSchool }}
      （{{ plan.gradient.maxSchoolCount }} 个志愿，占 {{ plan.gradient.maxSchoolSharePercent }}%）
    </el-descriptions-item>
    <el-descriptions-item v-if="plan.modelVersion || plan.dataVersion || plan.evaluatedAt" label="评估依据" :span="3">
      模型 {{ plan.modelVersion || '—' }} · 数据 {{ plan.dataVersion || '—' }} · 评估时间 {{ formatDateTime(plan.evaluatedAt) }}
    </el-descriptions-item>
    <el-descriptions-item v-if="plan.probabilities?.note" label="说明" :span="3">{{ plan.probabilities.note }}</el-descriptions-item>
    <el-descriptions-item v-if="plan.sharedAt" label="分享时间" :span="3">
      {{ formatDateTime(plan.sharedAt) }} 至 {{ formatDateTime(plan.expiresAt) }}
    </el-descriptions-item>
  </el-descriptions>
  <el-alert v-for="(tip, i) in plan.gradient?.tips || []" :key="i" :title="tip" type="warning"
            :closable="false" show-icon class="tip" />
</template>

<script setup>
import { formatDateTime } from '../utils/format'
import { riskTagType, averageText, coverageText, orderText } from '../utils/plan'

defineProps({ plan: { type: Object, required: true } })
</script>

<style scoped>
.desc { margin-bottom: 12px; overflow-wrap: anywhere; }
.tip { margin-bottom: 8px; }
</style>
