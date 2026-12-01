<script setup lang="ts">
import { computed } from "vue";
import { reportMarkup, richMarkup } from "./formattedText";

const props = defineProps<{ value?: string | null; html?: string | null; tables?: boolean }>();
const markup = computed(() => props.html
  ? reportMarkup(props.html, props.tables)
  : richMarkup(props.value ?? "", props.tables));
</script>

<template>
  <div v-if="markup !== undefined" class="rich-text" v-html="markup" />
  <div v-else class="rich-text">{{ value }}</div>
</template>

<style scoped>
.rich-text {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  overflow-x: auto;
}
.rich-text :deep(p),
.rich-text :deep(ol),
.rich-text :deep(ul) {
  margin-block: 0 0.5em;
}
.rich-text :deep(ol),
.rich-text :deep(ul) {
  padding-inline-start: 1.6em;
}
.rich-text :deep(table) { border-collapse: collapse; margin-block: 0.5em; }
.rich-text :deep(th),
.rich-text :deep(td) {
  min-width: 5em;
  border: 1px solid var(--line, #d6e0e7);
  padding: 0.35em 0.6em;
  text-align: start;
  vertical-align: top;
}
.rich-text :deep(th) { background: var(--surface-muted, #f4f7f9); }
</style>
