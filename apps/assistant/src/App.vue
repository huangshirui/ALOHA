<script setup lang="ts">
import { computed, ref } from 'vue'
import AlohaHub from '@aloha/ui/AlohaHub.vue'

import { InteractionRequestError, runInteraction } from './lib/interaction'
const settingsRoot=import.meta.env.VITE_ALOHA_SETTINGS_URL||'/settings/'
const settingsUrl=(settingsRoot.endsWith('/')?settingsRoot:settingsRoot+'/')+'?from=assistant'

type SurfaceState = 'idle' | 'submitting' | 'working' | 'completed' | 'failed'

const draft = ref('')
const latestInput = ref('')
const output = ref('')
const errorMessage = ref('')
const loginRequired = ref(false)
function reopenAssistant(){
  if(draft.value.trim()&&!window.confirm('重新登录将离开当前页面，未发送的内容不会自动保存。继续吗？'))return
  window.location.reload()
}
const state = ref<SurfaceState>('idle')
const conversationId = ref<string>()
const surfaceGeneration = ref(0)

const isWorking = computed(
  () => state.value === 'submitting' || state.value === 'working',
)
const canSend = computed(
  () => draft.value.trim().length > 0 && !isWorking.value,
)
const statusLabel = computed(() => {
  switch (state.value) {
    case 'submitting':
      return '正在连接 ALOHA…'
    case 'working':
      return 'ALOHA 正在处理…'
    case 'completed':
      return '已完成'
    case 'failed':
      return '执行失败'
    default:
      return '可以开始了'
  }
})

const submit = async () => {
  const text = draft.value.trim()
  if (!text || isWorking.value) {
    return
  }

  const generation = surfaceGeneration.value
  latestInput.value = text
  output.value = ''
  errorMessage.value = ''
  loginRequired.value = false
  state.value = 'submitting'

  try {
    await runInteraction(
      {
        conversationId: conversationId.value,
        text,
      },
      (event) => {
        if (generation !== surfaceGeneration.value) {
          return
        }

        switch (event.type) {
          case 'run.started':
            conversationId.value = event.conversationId
            if (draft.value.trim() === text) {
              draft.value = ''
            }
            state.value = 'working'
            break
          case 'output.delta':
            output.value += event.delta
            state.value = 'working'
            break
          case 'run.completed':
            state.value = 'completed'
            break
          case 'run.failed':
            errorMessage.value = event.error.message
            state.value = 'failed'
            break
        }
      },
    )
  } catch (error) {
    if (generation !== surfaceGeneration.value) {
      return
    }

    if (error instanceof InteractionRequestError) {
      loginRequired.value = error.status === 401
      errorMessage.value =
        loginRequired.value ? '登录状态已失效，请重新登录。消息不会自动重发。' :
        error.code === 'runtime_backend_not_configured'
          ? 'n8n Agent 后端尚未配置。'
          : 'ALOHA 暂时无法接受这个请求。'
    } else {
      errorMessage.value = 'ALOHA 暂时无法连接。'
    }
    state.value = 'failed'
  }
}

const newContext = () => {
  if (
    draft.value.trim() &&
    !window.confirm('当前还有未发送的草稿。要丢弃草稿并创建新上下文吗？')
  ) {
    return
  }

  surfaceGeneration.value += 1
  conversationId.value = undefined
  latestInput.value = ''
  output.value = ''
  errorMessage.value = ''
  loginRequired.value = false
  draft.value = ''
  state.value = 'idle'
}
</script>

<template>
  <main class="shell" data-aloha-surface="assistant">
    <header class="header">
      <AlohaHub current-app="assistant" :apps="[
        {id:'assistant',name:'Assistant'},
        {id:'health',name:'Health',href:undefined},
        {id:'finance',name:'Finance'},
        {id:'things',name:'Things'},
      ]" account-url="https://account.aisr.online/" :settings-url="settingsUrl"/>
      <strong>ALOHA</strong>
      <button class="icon-button" type="button" aria-label="新上下文" @click="newContext">
        ＋
      </button>
    </header>

    <section class="stage" aria-live="polite">
      <div class="work-surface">
        <p class="status">{{ statusLabel }}</p>

        <section v-if="latestInput" class="surface-section">
          <p class="surface-label">最新输入</p>
          <p class="source-text">{{ latestInput }}</p>
        </section>

        <section v-if="output || errorMessage || isWorking" class="surface-section">
          <p class="surface-label">ALOHA</p>
          <p v-if="output" class="output-text">{{ output }}</p>
          <p v-else-if="isWorking" class="placeholder-text">等待结果…</p>
          <p v-if="errorMessage" class="error-text">{{ errorMessage }}</p>
          <button v-if="loginRequired" type="button" @click="reopenAssistant">重新登录</button>
        </section>
      </div>
    </section>

    <form class="composer" @submit.prevent="submit">
      <input
        v-model="draft"
        aria-label="输入消息"
        autocomplete="off"
        placeholder="Ask ALOHA…"
      />
      <button type="submit" :disabled="!canSend">发送</button>
    </form>
  </main>
</template>
