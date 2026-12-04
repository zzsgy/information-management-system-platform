<script setup lang="ts">
import ConfirmedDateField from "../components/ConfirmedDateField.vue";

defineProps<{ label: string; minimum: string }>();
const value = defineModel<string>({ required: true });
</script>
<template>
  <label
    >{{ label }}
    <ConfirmedDateField
      type="datetime-local"
      time-zone="Asia/Shanghai"
      required
      :model-value="value"
      :min="minimum"
      @update:model-value="value = $event ? $event + ':00' : minimum"
    />
  </label>
</template>
