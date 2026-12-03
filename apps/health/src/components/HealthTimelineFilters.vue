<script setup lang="ts">
import type {TimelineFilter} from '../health-timeline'
defineProps<{selectedKind:TimelineFilter;disabled?:boolean;counts?:Record<TimelineFilter,number>}>()
const emit=defineEmits<{'update:selectedKind':[kind:TimelineFilter]}>()
const filters=[
  {id:'all' as const,label:'全部'},
  {id:'observation' as const,label:'测量'},
  {id:'event' as const,label:'事件'},
  {id:'assessment' as const,label:'评估'},
]
</script>
<template>
  <div class="health-filter-bar" role="group" aria-label="按记录类型筛选">
    <button v-for="option in filters" :key="option.id" type="button"
      :class="{active:selectedKind===option.id}" :aria-pressed="selectedKind===option.id" :disabled="disabled"
      @click="emit('update:selectedKind',option.id)">
      {{ option.label }} <span v-if="counts" class="health-filter-count">{{ counts[option.id] }}</span>
    </button>
  </div>
</template>
