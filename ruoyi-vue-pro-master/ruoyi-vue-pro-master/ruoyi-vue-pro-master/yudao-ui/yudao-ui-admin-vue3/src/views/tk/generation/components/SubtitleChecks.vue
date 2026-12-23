<template>
  <details class="subtitle-checks" :class="{ attention: checks.scriptMatch === 0 || checks.timingIssues || checks.obstructions }">
    <summary>{{ english ? 'Caption checks' : '字幕质检' }} · {{ english ? 'Timing coverage' : '可靠时间轴覆盖' }} {{ checks.timingCoverage / 10 }}%</summary>
    <div v-if="checks.scriptMatch != null">
      {{ english ? 'Script' : '配音稿与字幕' }}：{{ checks.scriptMatch ? (english ? 'Match' : '一致') : (english ? 'Review' : '需核对') }}
    </div>
    <div>{{ english ? 'Uncertain timing' : '时间轴待核对' }}：{{ checks.uncertain }} / {{ checks.segments }}</div>
    <div>{{ english ? 'Timing conflicts' : '时间冲突' }}：{{ checks.timingIssues }}</div>
    <div>{{ english ? 'Auto-fitted' : '自动缩放' }}：{{ checks.fitted }} · {{ english ? 'Min. size' : '最小比例' }} {{ checks.minimumScale }}%</div>
    <div>{{ english ? 'Possible overlap' : '疑似主体遮挡' }}：{{ checks.obstructions ?? (english ? 'Not checked' : '未检测') }}</div>
  </details>
</template>

<script setup lang="ts">
import type { TkGenerationTaskVO } from '@/api/tk/generation'
defineProps<{ checks: NonNullable<TkGenerationTaskVO['subtitleChecks']>; english: boolean }>()
</script>

<style scoped>
.subtitle-checks { font-size: 12px; line-height: 1.9; color: #475569; }
summary { cursor: pointer; font-weight: 600; }
.attention summary { color: #a34b07; }
</style>
