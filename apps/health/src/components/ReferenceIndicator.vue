<script setup lang="ts">
import { computed,ref,watch } from 'vue'
import { ArrowDown, ArrowUp } from 'lucide-vue-next'
import { referenceBasisLabel,type ReferenceComparison } from '../health-reference'

const props=defineProps<{
  comparison?:ReferenceComparison|null
  interactive?:boolean
}>()
const open=ref(false)
const basis=computed(()=>props.comparison?referenceBasisLabel(props.comparison):'')
const description=computed(()=>props.comparison?[props.comparison.label,basis.value,props.comparison.sourceNote].join(' · '):'')
watch(description,()=>{open.value=false})
</script>

<template>
  <!-- An in-range value is not an alert. Never nest an interactive indicator inside another button. -->
  <span v-if="props.comparison && props.comparison.position!=='within'" class="reference-indicator-wrap"
    :class="{'reference-interactive':props.interactive,'reference-open':open}">
    <button v-if="props.interactive" class="reference-indicator" type="button"
      :class="'reference-'+props.comparison.position"
      :aria-label="description" :aria-expanded="open"
      @click.stop="open=!open" @blur="open=false" @keydown.esc.stop="open=false">
      <ArrowUp v-if="props.comparison.position==='above'" :size="16" :stroke-width="2.25" aria-hidden="true"/>
      <ArrowDown v-else :size="16" :stroke-width="2.25" aria-hidden="true"/>
    </button>
    <span v-else class="reference-indicator" :class="'reference-'+props.comparison.position"
      role="img" :aria-label="description" :title="description">
      <ArrowUp v-if="props.comparison.position==='above'" :size="16" :stroke-width="2.25" aria-hidden="true"/>
      <ArrowDown v-else :size="16" :stroke-width="2.25" aria-hidden="true"/>
    </span>
    <span v-if="props.interactive" class="reference-popover" role="tooltip">
      <b>{{ props.comparison.label }}</b><span>{{ basis }}</span><span>{{ props.comparison.sourceNote }}</span>
    </span>
  </span>
</template>

<style scoped>
.reference-indicator-wrap {position:relative;display:inline-flex;flex:none;vertical-align:middle;}
.reference-indicator {
  display:inline-flex;align-items:center;justify-content:center;
  width:1.4rem;height:1.4rem;flex:none;border-radius:50%;
  color:var(--health-attention-watch);
  background:color-mix(in srgb,var(--health-attention-watch) 10%,transparent);
  vertical-align:middle;border:0;padding:0;
}
button.reference-indicator {cursor:pointer}
button.reference-indicator:focus-visible {outline:2px solid var(--health-brand);outline-offset:2px}
.reference-popover {
  display:none;position:absolute;z-index:30;inset-inline-end:0;top:calc(100% + .4rem);
  width:max-content;max-width:min(16rem,calc(100vw - 3rem));padding:.6rem .75rem;
  background:var(--health-surface);border:1px solid var(--health-border-soft);
  border-radius:.6rem;box-shadow:0 4px 16px #0002;color:var(--health-ink);
  font-size:.75rem;line-height:1.5;text-align:left;white-space:normal;overflow-wrap:anywhere;
}
.reference-popover span,.reference-popover b {display:block;color:inherit;font-size:inherit;white-space:normal}
.reference-open .reference-popover,button.reference-indicator:focus-visible ~ .reference-popover {display:block}
@media (hover:hover) { .reference-interactive:hover .reference-popover {display:block} }
</style>
