<script setup lang="ts">
defineProps<{text?:string;error?:string;rebuild?:boolean}>()
defineEmits<{retry:[];rebuild:[]}>()
</script>
<template>
  <div class="health-read-status" :class="{'has-problem':error||rebuild}" aria-live="polite">
    <span v-if="error" role="alert">{{ error }} <button type="button" class="inline-link" @click="$emit('retry')">重试</button></span>
    <span v-else-if="rebuild">已加载的记录较多，保留上次数据。 <button type="button" class="inline-link" @click="$emit('rebuild')">重新加载首批</button></span>
    <span v-else-if="text">{{ text }}</span>
  </div>
</template>
<style scoped>
.health-read-status {min-width:0;color:var(--health-muted);font-size:var(--health-type-caption);line-height:1.4;overflow-wrap:anywhere;}
.health-read-status [role=alert] {color:var(--health-danger);}
</style>
