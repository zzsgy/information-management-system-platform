<script setup lang="ts">
import { onMounted, ref, inject } from "vue";
import Icon from "../preview/PlatformIcon.vue";
/** 对话框的业务提交由调用页提供。只读内容不提供提交按钮。 */
const props = defineProps<{
  title: string;
  action?: string;
  save?: () => Promise<unknown>;
}>();
const emit = defineEmits<{ close: []; saved: [] }>();
const inform = inject<(text: string) => void>("inform")!;
const dialog = ref<HTMLDialogElement>(),
  busy = ref(false),
  error = ref("");
onMounted(() => dialog.value?.showModal());
/** 等待后端确认后关闭并刷新；出错时保留输入以便修正。 */
async function submit() {
  if (busy.value || !props.save) return;
  error.value = "";
  busy.value = true;
  try {
    // 返回 false 表示批量导入尚在核对阶段，保留对话框，暂不提示成功。
    if ((await props.save()) === false) return;
    inform(props.action + "成功");
    emit("saved");
  } catch (failure) {
    error.value = (failure as Error).message;
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <dialog
    ref="dialog"
    class="form-dialog flow-dialog office-dialog"
    aria-labelledby="office-dialog-title"
    @cancel.prevent="!busy && emit('close')"
  >
    <form class="flow-dialog-shell" @submit.prevent="submit">
      <header class="flow-dialog-header">
        <h2 id="office-dialog-title">{{ title }}</h2>
        <button
          type="button"
          class="icon-button"
          aria-label="关闭"
          :disabled="busy"
          @click="emit('close')"
        >
          <Icon name="close" />
        </button>
      </header>
      <div class="flow-dialog-body">
        <section class="flow-dialog-section"><slot /></section>
      </div>
      <p v-if="error" class="form-error" role="alert">{{ error }}</p>
      <footer class="flow-dialog-footer">
        <button
          type="button"
          class="secondary"
          :disabled="busy"
          @click="emit('close')"
        >
          {{ save ? "取消" : "关闭" }}
        </button>
        <button v-if="save" class="primary" :disabled="busy">
          {{ busy ? "提交中…" : action }}
        </button>
      </footer>
    </form>
  </dialog>
</template>
<style>
.office-dialog .form-error {
  margin: 6px 24px;
  overflow-wrap: anywhere;
}
.office-dialog .flow-dialog-fields {
  align-items: start;
}
.office-dialog .flow-dialog-section :is(label, input, textarea, select) {
  min-width: 0;
}
.office-dialog .flow-dialog-section label > :is(input, textarea, select) {
  width: 100%;
}
.office-dialog .office-note {
  background: var(--surface-muted);
  border-radius: 8px;
  padding: 12px 16px;
  line-height: 1.7;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
@media (max-width: 580px) {
  .office-dialog .flow-dialog-fields {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
