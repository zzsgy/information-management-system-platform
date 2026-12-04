<script setup lang="ts">
import { onMounted, onUnmounted, ref } from "vue";

const props = defineProps<{
  title: string;
  anchor: HTMLElement;
  canConfirm: boolean;
}>();
const emit = defineEmits<{ confirm: []; dismiss: [] }>();
const dialog = ref<HTMLDialogElement>();

/** 原生模态层在待办等外层 dialog 内也能独立接收 Escape，并在关闭时归还焦点。 */
function position() {
  const panel = dialog.value!;
  const field = props.anchor.getBoundingClientRect();
  const gap = 6,
    edge = 8;
  const left = Math.max(
    edge,
    Math.min(field.left, window.innerWidth - panel.offsetWidth - edge),
  );
  const below = field.bottom + gap;
  const top =
    below + panel.offsetHeight <= window.innerHeight - edge
      ? below
      : Math.max(edge, field.top - panel.offsetHeight - gap);
  panel.style.left = left + "px";
  panel.style.top = top + "px";
}
let resize: ResizeObserver;
onMounted(() => {
  dialog.value!.showModal();
  position();
  resize = new ResizeObserver(position);
  resize.observe(dialog.value!);
  window.addEventListener("resize", position);
});
onUnmounted(() => {
  resize.disconnect();
  window.removeEventListener("resize", position);
});
function confirm() {
  if (!props.canConfirm) return;
  emit("confirm");
  dialog.value!.close();
}
</script>
<template>
  <Teleport to="body">
    <dialog
      ref="dialog"
      class="time-selection-dialog"
      :aria-label="title"
      @close="emit('dismiss')"
      @click.self="dialog?.close()"
    >
      <div class="selection-body"><slot /></div>
      <footer>
        <div class="shortcuts"><slot name="shortcuts" /></div>
        <button type="button" @click="dialog?.close()">取消</button>
        <button
          type="button"
          class="apply"
          :disabled="!canConfirm"
          @click="confirm"
        >
          确定
        </button>
      </footer>
    </dialog>
  </Teleport>
</template>
<style scoped>
.time-selection-dialog {
  position: fixed;
  inset: auto;
  margin: 0;
  padding: 0;
  width: min(332px, calc(100vw - 16px));
  max-width: none;
  max-height: calc(100dvh - 16px);
  overflow: hidden;
  color: var(--ink);
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--radius-panel, 12px);
  box-shadow: 0 6px 28px #18273b38;
  font-family: var(--interface-font-family);
  font-size: 14px;
}
.time-selection-dialog[open] {
  display: flex;
  flex-direction: column;
}
.time-selection-dialog::backdrop {
  background: transparent;
}
.selection-body {
  overflow: auto;
  min-height: 0;
}
footer {
  display: flex;
  flex: none;
  align-items: center;
  gap: 6px;
  padding: 10px;
  border-top: 1px solid var(--line);
}
.shortcuts {
  display: flex;
  gap: 2px;
  margin-right: auto;
}
footer button,
.shortcuts :deep(button) {
  font: inherit;
  line-height: 1.4;
  min-height: 32px;
  padding: 4px 10px;
  border-radius: 6px;
  background: transparent;
  border: 1px solid var(--line);
  color: inherit;
  cursor: pointer;
}
.shortcuts :deep(button) {
  padding-inline: 5px;
  border-color: transparent;
  color: var(--brand);
}
footer .apply {
  background: var(--brand);
  border-color: var(--brand);
  color: var(--brand-contrast, white);
}
footer button:disabled {
  opacity: 0.5;
  cursor: default;
}
</style>
