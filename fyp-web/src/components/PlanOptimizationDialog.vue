<template>
  <el-dialog v-model="visible" title="志愿优化预览" width="min(920px, 95vw)" top="5vh" append-to-body
             :show-close="!saving" :close-on-click-modal="false" :close-on-press-escape="!saving"
             @closed="emit('close')">
    <div class="preview" :aria-busy="loading || saving">
      <el-skeleton v-if="loading" animated :rows="5" />
      <el-alert v-else-if="error" type="warning" show-icon :closable="false" :title="error" />
      <template v-else-if="preview">
        <h3>{{ preview.name }} · {{ preview.changed ? '保留全部原志愿，新增 ' + additions + ' 项' : '暂无可应用的调整' }}</h3>
        <p v-if="preview.changed">确认后生成独立草稿，保留已有备注。原方案、确认状态和分享链接都不会改变。</p>
        <div v-if="preview.proposals.length" class="comparison">
          <section v-for="(stats, index) in [preview.before, preview.after]" :key="index">
            <div class="heading">
              <strong>{{ index ? '优化后' : '优化前' }} · {{ stats.total }} 项</strong>
              <el-tag effect="plain" :type="riskTagType(stats.riskLevel)">{{ stats.riskLevel }}</el-tag>
            </div>
            <div>冲 {{ stats.chong }}　稳 {{ stats.wen }}　保 {{ stats.bao }}　待评估 {{ stats.unknown }}</div>
            <div>{{ stats.schoolCount }} 所院校 · 单校最高占比 {{ stats.maxSchoolSharePercent }}%</div>
          </section>
        </div>
        <ul class="notes">
          <li v-for="note in preview.notes" :key="note">{{ note }}</li>
        </ul>
        <el-alert type="warning" show-icon :closable="false"
                  title="仅基于已收录的招生项目和历史门槛估计。资格、体检、收费和填报数量限制仍须核对当年招生章程及省考试院规定。" />
        <div v-if="preview.proposals.length" class="basis">
          两组统计按同一模型重新评估。模型 {{ preview.modelVersion }} · 数据 {{ preview.dataVersion }}
        </div>
        <ol class="proposals">
          <li v-for="p in preview.proposals" :key="p.item.sortOrder" :class="{ added: p.previousOrder == null }">
            <strong class="order">{{ p.previousOrder == null ? '新增' : '原 ' + p.previousOrder }} → {{ p.item.sortOrder }}</strong>
            <div class="target">
              <strong>{{ p.item.schoolName }} · {{ p.item.majorName || '专业待补全' }}</strong>
              <span v-if="p.item.majorNote">（{{ p.item.majorNote }}）</span>
              <div class="meta">{{ [p.item.batch, p.schoolProvince, p.city].filter(Boolean).join(' · ') }}
                <span v-if="p.previousOrder == null"> · {{ p.tuition == null ? '学费待核实' : p.tuition + ' 元/年' }}</span>
              </div>
              <div>{{ p.reason }}</div>
              <details :open="p.item.eligibility !== 'MATCH'">
                <summary>专业组、选科及评估依据</summary>
                <TargetNotes :item="p.item" />
              </details>
            </div>
            <el-tag :type="bucketType(p.item.bucket)" effect="plain">
              {{ p.item.bucket || '待评估' }}
              <span v-if="p.item.probability != null"> · {{ bucketPercent(Math.round(p.item.probability * 1000) / 10, p.item.bucket, preview) }}</span>
            </el-tag>
          </li>
        </ol>
        <ul v-if="preview.changed && preview.after.tips?.length" class="notes">
          <li v-for="tip in preview.after.tips" :key="tip">{{ tip }}</li>
        </ul>
      </template>
    </div>
    <template #footer>
      <div class="actions">
        <el-button :disabled="saving" @click="visible = false">{{ preview?.changed ? '取消' : '关闭' }}</el-button>
        <el-button :disabled="loading || saving" @click="load(true)">重新预览</el-button>
        <el-button v-if="preview?.changed" type="primary" :loading="saving" @click="apply">确认生成新草稿</el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { applyPlanOptimization, previewPlanOptimization } from '../api/recommend'
import { bucketType, riskTagType, bucketPercent } from '../utils/plan'
import TargetNotes from './TargetNotes.vue'

const props = defineProps({ planId: { type: [Number, String], required: true } })
const emit = defineEmits(['close', 'applied'])
const visible = ref(true)
const preview = ref(null)
const loading = ref(false)
const saving = ref(false)
const error = ref('')
const additions = computed(() => preview.value?.proposals.filter(p => p.previousOrder == null).length ?? 0)

async function load(refresh = false) {
  if (loading.value || saving.value) return
  loading.value = true
  error.value = ''
  preview.value = null
  try {
    const data = await previewPlanOptimization(props.planId, refresh)
    if (data?.planId !== props.planId || (data.changed && !data.fingerprint)) {
      throw new Error('方案预览不完整，请重新预览')
    }
    preview.value = data
  } catch (err) {
    error.value = err.message || '暂时无法生成预览，请重试'
  } finally {
    loading.value = false
  }
}

async function apply() {
  if (saving.value || !preview.value?.changed) return
  saving.value = true
  try {
    const draft = await applyPlanOptimization(props.planId, preview.value.fingerprint)
    emit('applied', draft)
  } catch (err) {
    preview.value = null
    error.value = err.isAxiosError ? '无法确认是否已生成草稿，请先刷新方案列表核对。' : err.message || '请重新预览'
  } finally {
    saving.value = false
  }
}

onMounted(() => load())
</script>

<style scoped>
.preview {
  max-height: 68vh;
  overflow: auto;
  overflow-wrap: anywhere;
  line-height: 1.65;
}
h3 { margin: 0; color: var(--el-text-color-primary); }
p, .notes, .basis { margin: 10px 0; }
.notes { padding-left: 20px; }
.comparison { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(255px, 100%), 1fr)); gap: 12px; }
section { background: var(--el-fill-color-light); padding: 12px 16px; border-radius: 8px; }
section:last-child, .added { background: var(--el-color-primary-light-9); }
.heading, .actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.heading { justify-content: space-between; margin-bottom: 6px; }
.actions { justify-content: flex-end; }
.actions .el-button { margin-left: 0; }
.meta, .basis { color: var(--el-text-color-regular); font-size: 13px; }
.proposals { list-style: none; margin: 0; padding: 0; }
.proposals li {
  display: grid;
  align-items: start;
  grid-template-columns: 94px 1fr auto;
  gap: 8px;
  border-top: 1px solid var(--el-border-color-lighter);
  padding: 12px;
}
.target { min-width: 0; }
summary, .added .order { color: var(--el-color-primary-dark-2); }
summary { cursor: pointer; font-size: 13px; }
@media (max-width: 560px) {
  .preview { max-height: 60vh; }
  .proposals li { grid-template-columns: 1fr auto; }
  .target { grid-area: 2 / 1 / auto / -1; }
}
</style>
