<template>
  <div class="minimax-voice-selector" :class="{ 'qwen-selector': isQwen, 'english-ui': isEn }">
    <el-radio-group
      v-model="filter.favoritesOnly"
      :disabled="disabled"
      :aria-label="tt('voice.favoriteFilter')"
    >
      <el-radio-button :value="false">{{ tt('voice.allVoices') }} ({{ options.length }})</el-radio-button>
      <el-radio-button :value="true"
        >{{ tt('voice.myFavorites') }} ({{ favoriteCount }})</el-radio-button
      >
    </el-radio-group>
    <div class="minimax-voice-filters" :class="{ 'qwen-filters': isQwen, 'with-accents': showAccents }">
      <el-input v-model="filter.name" clearable :placeholder="tt('voice.searchPlaceholder')" :aria-label="tt('voice.searchPlaceholder')">
        <template #prefix><Icon icon="ep:search" /></template>
      </el-input>
      <el-select v-if="!isQwen" v-model="filter.language" clearable :placeholder="tt('voice.language')">
        <el-option v-for="item in languageOptions" :key="item" :label="item" :value="item" />
      </el-select>
      <el-select v-if="!isQwen" v-model="filter.country" clearable :placeholder="tt('voice.country')">
        <el-option v-for="item in countryOptions" :key="item" :label="item" :value="item" />
      </el-select>
      <el-select v-if="isQwen" v-model="filter.gender" :aria-label="tt('voice.gender')" :empty-values="[null, undefined]">
        <el-option v-for="(count, gender) in facets.gender" :key="gender" :value="gender"
          :label="`${genderLabel(gender)} (${count})`" :disabled="!!gender && !count" />
      </el-select>
      <el-select v-else v-model="filter.gender" clearable :placeholder="tt('voice.gender')">
        <el-option v-for="item in genderOptions" :key="item" :label="genderLabel(item)" :value="item" />
      </el-select>
      <el-select v-if="showAccents" v-model="filter.accent" :aria-label="tt('voice.allAccents')" :empty-values="[null, undefined]">
        <el-option v-for="(count, accent) in facets.accent" :key="accent" :value="accent"
          :label="`${accentLabel(accent)} (${count})`" :disabled="!!accent && !count" />
      </el-select>
    </div>

    <div ref="list" v-loading="loading" class="minimax-voice-list" role="radiogroup" :aria-label="tt('voice.allVoices')">
      <div
        v-for="option in filteredOptions"
        :key="option.voiceId"
        class="minimax-voice-option"
        :class="{
          selected: modelValue === option.voiceId,
          disabled: disabled || option.unavailable
        }"
        role="radio"
        :aria-checked="modelValue === option.voiceId"
        :aria-disabled="disabled || option.unavailable"
        :tabindex="disabled || option.unavailable ? -1 : 0"
        @click="selectVoice(option.voiceId)"
        @keydown.enter.prevent="selectVoice(option.voiceId)"
        @keydown.space.prevent="selectVoice(option.voiceId)"
      >
        <span v-if="isQwen" class="voice-marker" aria-hidden="true"></span>
        <span class="minimax-voice-main">
          <strong :title="option.label">{{ option.label }}</strong>
          <span v-if="isQwen" class="voice-tags">
            <span v-if="option.gender" class="voice-tag" :class="option.gender">{{ genderLabel(option.gender) }}</span>
            <span v-if="voiceAccent(option)" class="voice-tag accent" :class="{ regional: voiceAccent(option) !== '普通话' }">
              {{ accentLabel(voiceAccent(option)) }}
            </span>
          </span>
          <template v-else>
            <small v-if="option.language || option.country || option.gender">{{
              [option.language, option.country, option.gender && genderLabel(option.gender)].filter(Boolean).join(' · ')
            }}</small>
            <small v-if="option.description">{{ option.description }}</small>
          </template>
          <small v-if="option.unavailable">{{ tt('voice.unavailableFavorite') }}</small>
        </span>
        <span class="minimax-voice-actions" @click.stop @keydown.stop>
          <el-tooltip
            :content="playingVoiceId === option.voiceId ? tt('voice.stop') : tt('voice.preview')"
          >
            <el-button
              circle
              text
              :class="{ playing: playingVoiceId === option.voiceId }"
              :aria-label="
                playingVoiceId === option.voiceId
                  ? tt('voice.stopPreview')
                  : tt('voice.previewVoice')
              "
              :disabled="disabled || option.unavailable || !option.previewUrl"
              @click="togglePreview(option)"
            >
              <Icon
                :icon="playingVoiceId === option.voiceId ? 'ep:video-pause' : 'ep:video-play'"
              />
            </el-button>
          </el-tooltip>
          <el-tooltip
            :content="option.favorite ? tt('voice.removeFavorite') : tt('voice.favorite')"
          >
            <el-button
              circle
              text
              :aria-label="option.favorite ? tt('voice.removeFavorite') : tt('voice.favoriteVoice')"
              :loading="favoriteState.pending === option.voiceId"
              :aria-pressed="option.favorite"
              :disabled="
                disabled ||
                favoritesDisabled ||
                loading ||
                Boolean(favoriteState.pending) ||
                (option.favoriteDisabled && !option.favorite)
              "
              @click="toggleFavorite(option)"
            >
              <Icon :icon="option.favorite ? 'ep:star-filled' : 'ep:star'" />
            </el-button>
          </el-tooltip>
        </span>
      </div>
      <el-empty
        v-if="!loading && !filteredOptions.length"
        :description="tt(getVoiceEmptyState(options, filter))"
        :image-size="56"
      />
    </div>
    <div v-if="isQwen && selectedSummary" class="voice-selection" aria-live="polite">
      {{ tt('voice.selected') }}{{ isEn ? ':' : '：' }}<strong :title="selectedSummary">{{ selectedSummary }}</strong>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  TkMiniMaxVoiceApi,
  TkVoiceFavoriteApi,
  type TkMiniMaxVoiceOptionVO,
  type TkFavoriteVoiceProvider
} from '@/api/tk/voice'
import { filterVoiceOptions, getVoiceEmptyState, persistVoiceFavorite, voiceAccent, voiceFacets } from '../voiceFavorites.mjs'
import { useTkI18n } from '@/hooks/web/useTkI18n'

const props = defineProps<{
  modelValue: string
  provider?: TkFavoriteVoiceProvider
  options: TkMiniMaxVoiceOptionVO[]
  loading?: boolean
  disabled?: boolean
  favoritesDisabled?: boolean
  isEn?: boolean
}>()

const emit = defineEmits<{
  (event: 'update:modelValue', value: string): void
  (event: 'favorite-change', voiceId: string, favorite: boolean): void
}>()

const filter = reactive({ name: '', language: '', country: '', gender: '', accent: '', favoritesOnly: false })
const { tt } = useTkI18n()
const list = ref<HTMLElement>()
const isQwen = computed(() => props.provider === 'QWEN')
const showAccents = computed(() => isQwen.value && props.options.some((v) => voiceAccent(v)))
const facets = computed(() => voiceFacets(props.options, filter))
const genderLabel = (value: string) => {
  if (!value) return tt('voice.allGenders')
  return ['female', 'male'].includes(value) ? tt(`voice.${value}`) : value
}
const accentLabel = (value: string) => {
  if (!value) return tt('voice.allAccents')
  if (value === 'regional') return tt('voice.regional')
  const key = `voice.accent.${value}`
  const label = tt(key)
  return label === key ? value : label
}
const selectedSummary = computed(() => {
  const option = props.options.find((v) => v.voiceId === props.modelValue)
  if (!option) return ''
  const accent = voiceAccent(option)
  return [option.label, option.gender && genderLabel(option.gender), accent && accentLabel(accent)].filter(Boolean).join(' · ')
})
const currentAudio = ref<HTMLAudioElement>()
const playingVoiceId = ref('')
const favoriteState = reactive({ pending: '' })
const favoriteCount = computed(() => props.options.filter((option) => option.favorite).length)

const uniqueValues = (field: 'language' | 'country' | 'gender') =>
  computed(() => [...new Set(props.options.map((option) => option[field]).filter(Boolean))])

const languageOptions = uniqueValues('language')
const countryOptions = uniqueValues('country')
const genderOptions = uniqueValues('gender')
const filteredOptions = computed(() => filterVoiceOptions(props.options, filter))

const selectVoice = (voiceId: string) => {
  if (!props.disabled && !props.options.find((option) => option.voiceId === voiceId)?.unavailable) {
    emit('update:modelValue', voiceId)
  }
}

const stopPreview = () => {
  const audio = currentAudio.value
  if (audio) {
    audio.onended = null
    audio.onerror = null
    audio.pause()
  }
  currentAudio.value = undefined
  playingVoiceId.value = ''
}

const togglePreview = async (option: TkMiniMaxVoiceOptionVO) => {
  if (playingVoiceId.value === option.voiceId) {
    stopPreview()
    return
  }
  stopPreview()
  const audio = new Audio(option.previewUrl)
  currentAudio.value = audio
  playingVoiceId.value = option.voiceId
  audio.onended = () => {
    if (currentAudio.value !== audio) {
      return
    }
    stopPreview()
  }
  audio.onerror = () => {
    if (currentAudio.value !== audio) {
      return
    }
    stopPreview()
    ElMessage.error(tt('voice.previewFailed'))
  }
  try {
    await audio.play()
  } catch {
    if (currentAudio.value !== audio) {
      return
    }
    stopPreview()
    ElMessage.error(tt('voice.previewFailed'))
  }
}

const toggleFavorite = async (option: TkMiniMaxVoiceOptionVO) => {
  if (
    props.disabled ||
    props.favoritesDisabled ||
    props.loading ||
    (option.favoriteDisabled && !option.favorite)
  )
    return
  try {
    await persistVoiceFavorite(
      favoriteState,
      option,
      async (voiceId: string, favorite: boolean) => {
        if (!favorite) {
          await TkVoiceFavoriteApi.unfavorite(props.provider || 'MINIMAX', voiceId)
        } else if (!props.provider || props.provider === 'MINIMAX') {
          await TkMiniMaxVoiceApi.favorite(voiceId)
        } else {
          await TkVoiceFavoriteApi.favorite(props.provider, voiceId)
        }
      },
      (voiceId: string, favorite: boolean) => emit('favorite-change', voiceId, favorite)
    )
  } catch {
    ElMessage.error(tt('voice.favoriteFailed'))
  }
}

watch(showAccents, (visible) => {
  if (!visible) filter.accent = ''
})
watch(filter, () => {
  if (list.value) list.value.scrollTop = 0
  stopPreview()
})
watch(
  () => props.disabled,
  (disabled) => disabled && stopPreview()
)
onBeforeUnmount(stopPreview)
</script>

<style scoped>
.minimax-voice-selector {
  container-type: inline-size;
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  min-width: 0;
  gap: 10px;
  line-height: 1.4;
}

.minimax-voice-filters {
  display: grid;
  grid-template-columns: minmax(0, 1.4fr) repeat(3, minmax(0, 1fr));
  gap: 8px;
}

.minimax-voice-list {
  height: clamp(180px, 30vh, 280px);
  min-width: 0;
  overflow: hidden auto;
  border: 1px solid var(--el-border-color-light);
  border-radius: 6px;
  background: var(--el-bg-color);
  overscroll-behavior: contain;
}

.minimax-voice-option {
  display: flex;
  box-sizing: border-box;
  min-height: 46px;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 6px 8px 6px 12px;
  color: var(--el-text-color-primary);
  text-align: left;
  cursor: pointer;
  background: var(--el-bg-color);
  border: 0;
  border-bottom: 1px solid var(--el-border-color-lighter);
}

.minimax-voice-option:last-child {
  border-bottom: 0;
}

.minimax-voice-option:not(.disabled, .selected):hover {
  background: var(--el-fill-color-light);
}

.minimax-voice-option:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: -2px;
}

.minimax-voice-option.selected {
  background: var(--el-color-primary-light-9);
  box-shadow: inset 3px 0 var(--el-color-primary);
}

.minimax-voice-option.disabled {
  cursor: not-allowed;
  opacity: 0.65;
}

.minimax-voice-main {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  flex: 1 1 auto;
  min-width: 0;
  align-items: center;
  gap: 3px;
}

.voice-marker {
  width: 14px;
  height: 14px;
  box-sizing: border-box;
  flex: none;
  border: 1px solid var(--el-border-color-darker);
  border-radius: 50%;
  background: var(--el-bg-color);
}

.selected .voice-marker {
  border: 4px solid var(--el-color-primary);
}

.qwen-selector .minimax-voice-main {
  grid-template-columns: minmax(0, 1fr) auto;
  gap: 4px 8px;
}

.minimax-voice-main strong,
.voice-selection strong {
  font-weight: 600;
  font-size: 14px;
  line-height: 20px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.voice-tags {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}

.voice-tag {
  min-width: 40px;
  box-sizing: border-box;
  padding: 1px 6px;
  border-radius: 4px;
  font-size: 12px;
  line-height: 18px;
  text-align: center;
  color: #516079;
  background: #eff2f6;
}

.voice-tag.accent { min-width: 52px; }
.english-ui .voice-tag { min-width: 56px; }
.english-ui .voice-tag.accent { min-width: 94px; }
.voice-tag.male { color: #1d5daf; background: #e5f0ff; }
.voice-tag.female { color: #aa365f; background: #ffecf2; }
.voice-tag.regional { color: #08705d; background: #e0f5ed; }

.voice-selection {
  display: flex;
  gap: 6px;
  align-items: center;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  white-space: nowrap;
}

.voice-selection strong {
  color: var(--el-text-color-regular);
  font-size: 13px;
}

.minimax-voice-main small {
  overflow: hidden;
  color: var(--el-text-color-secondary);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.minimax-voice-actions {
  display: flex;
  flex: 0 0 66px;
  gap: 2px;
  justify-content: flex-end;
}

.minimax-voice-actions :deep(.el-button) {
  width: 32px;
  height: 32px;
  padding: 0;
  margin: 0;
}

.minimax-voice-actions :deep(.el-button[aria-pressed='true']) { color: #c78008; }
.minimax-voice-actions :deep(.el-button.playing) { color: var(--el-color-primary); }

.qwen-filters {
  grid-template-columns: minmax(0, 1.4fr) minmax(0, 1fr);
}

.qwen-filters.with-accents {
  grid-template-columns: minmax(0, 1.5fr) repeat(2, minmax(0, 1fr));
}

@container (max-width: 510px) {
  .minimax-voice-filters, .qwen-filters.with-accents {
    grid-template-columns: 1fr 1fr;
  }

  .qwen-filters.with-accents > .el-input { grid-column: 1 / -1; }

  .minimax-voice-option { gap: 6px; padding-inline: 8px 4px; }
}

@container (max-width: 375px) {
  .english-ui .minimax-voice-main { grid-template-columns: minmax(0, 1fr); }
  .minimax-voice-selector :deep(.el-radio-button__inner) { padding-inline: 8px; }
}

@container (max-width: 305px) {
  .qwen-selector .minimax-voice-main { grid-template-columns: minmax(0, 1fr); }
  .minimax-voice-filters, .qwen-filters.with-accents { grid-template-columns: minmax(0, 1fr); }
  .minimax-voice-selector :deep(.el-radio-button__inner) { font-size: 12px; }
}
</style>
