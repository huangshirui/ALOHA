<script setup lang="ts">
import { computed } from 'vue'
import { Activity, Plus } from 'lucide-vue-next'
import { labelFrom, observationValue, valueTypes, type Metric, type Observation } from '../demo-model'
import { compareReference, referenceBasisLabel } from '../health-reference'
import ReferenceIndicator from './ReferenceIndicator.vue'

const props=defineProps<{metric:Metric;latest?:Observation;ready:boolean;failed?:boolean;concern?:boolean}>()
const emit=defineEmits<{open:[];measure:[]}>()
const comparison=computed(()=>props.ready&&props.latest?compareReference(props.metric,props.latest).comparison:undefined)
const basis=computed(()=>comparison.value?referenceBasisLabel(comparison.value):labelFrom(valueTypes,props.metric.valueType)+(props.metric.valueType==='number'&&props.ready&&props.latest?' · 未判定':''))
</script>

<template>
  <div class="list-row metric-list-row">
    <button type="button" class="metric-row-open" :class="{'concern-metric-link':concern}" @click="emit('open')">
      <span class="list-icon"><Activity :size="19"/></span>
      <span class="row-main"><b>{{ metric.name }}</b><small>{{ basis }}</small></span>
      <span class="metric-row-reading">
        <strong class="list-value">{{ !ready?(failed?'读取失败':'加载中…'):latest?observationValue(latest,metric):'—' }}</strong>
        <small v-if="ready">{{ latest?latest.observedDate.replace(/-/g,'.'):'暂无测量' }}</small>
      </span>
    </button>
    <ReferenceIndicator :comparison="comparison" interactive/>
    <button type="button" class="metric-row-add" :aria-label="'添加测量：'+metric.name" :title="'添加测量：'+metric.name" @click="emit('measure')"><Plus :size="18"/></button>
    <slot/>
  </div>
</template>
