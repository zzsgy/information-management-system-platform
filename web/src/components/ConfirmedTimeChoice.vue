<script setup lang="ts">
import { computed, ref } from "vue";
import SelectionDialog from "./SelectionDialog.vue";

const props = defineProps<{
  label: string;
  modelValue: string;
  options: { value: string; label: string; disabled?: boolean }[];
  disabled?: boolean;
}>();
const emit = defineEmits<{ "update:modelValue": [string] }>();
const button = ref<HTMLButtonElement>();
const opened = ref(false),
  draft = ref("");
const selected = computed(
  () =>
    props.options.find((option) => option.value === props.modelValue)?.label,
);
function open() {
  draft.value = props.modelValue;
  opened.value = true;
}
</script>
<template>
  <button
    ref="button"
    class="time-choice"
    type="button"
    :disabled="disabled"
    aria-haspopup="dialog"
    :aria-expanded="opened"
    :aria-label="label + '，' + selected"
    @click="open"
  >
    {{ selected }} <span aria-hidden="true">▾</span>
  </button>
  <SelectionDialog
    v-if="opened && button"
    :anchor="button"
    :title="label"
    :can-confirm="true"
    @dismiss="opened = false"
    @confirm="draft !== modelValue && emit('update:modelValue', draft)"
  >
    <label class="choice-label"
      >{{ label }}
      <select v-model="draft">
        <option
          v-for="option in options"
          :key="option.value"
          :value="option.value"
          :disabled="option.disabled"
        >
          {{ option.label }}
        </option>
      </select>
    </label>
  </SelectionDialog>
</template>
<style scoped>
.time-choice,
.choice-label select {
  font: inherit;
  text-align: start;
  background: var(--surface);
  color: var(--ink);
  border-radius: var(--radius-control, 8px);
  border: 1px solid var(--line);
  padding: 6px 10px;
  min-height: 34px;
}
.time-choice {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.choice-label {
  display: grid;
  gap: 8px;
  padding: 16px;
}
</style>
