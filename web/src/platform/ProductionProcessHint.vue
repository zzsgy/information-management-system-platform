<script setup lang="ts">
import { computed } from "vue";
import { processDeviation, processLabel, type ProcessStandard } from "./productionStandards";

const props = defineProps<{ metric: ProcessStandard & { unit: string }; value?: string | number | null }>();
const label = computed(() => processLabel(props.metric));
const deviation = computed(() => processDeviation(props.metric, props.value));
</script>

<template>
  <small v-if="label" class="run-standard">
    工艺标准 · {{ label }}
    <strong v-if="deviation" role="status">{{ deviation }}，请核对</strong>
  </small>
</template>
