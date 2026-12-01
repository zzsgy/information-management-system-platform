<script setup lang="ts">
import RichTextEditor from "./RichTextEditor.vue";
import { onBeforeUnmount, ref, watch } from "vue";
import { api } from "./api";

const props = defineProps<{
  meetingId: string;
  initial: string | null;
  disabled: boolean;
}>();
const decisions = ref(props.initial ?? "");
let saved = decisions.value;
let pending: Promise<void> | undefined;
let timer: ReturnType<typeof setTimeout> | undefined;
const status = ref("");
const error = ref("");

/** 刷新协调结论时带入新底稿，保留正在输入或等待保存的正文。 */
watch(() => props.initial, (value, previous) => {
  if (!pending && decisions.value === saved && saved === (previous ?? "")) {
    decisions.value = saved = value ?? "";
  }
});

function scheduleSave() {
  clearTimeout(timer);
  status.value = "待保存";
  error.value = "";
  timer = setTimeout(() => void flush(), 650);
}

/** 关闭详情或结束会议时先等已发出的请求，再保存最新输入。 */
async function flush() {
  clearTimeout(timer);
  try {
    while (pending || decisions.value !== saved) {
      if (pending) {
        await pending;
        continue;
      }
      const snapshot = decisions.value;
      error.value = "";
      status.value = "保存中";
      pending = api("/meetings/" + props.meetingId + "/live-decisions", {
        method: "PUT",
        body: JSON.stringify({ decisions: snapshot }),
      })
        .then(() => {
          saved = snapshot;
          status.value = "已保存";
        })
        .finally(() => {
          pending = undefined;
        });
      await pending;
    }
    return true;
  } catch (e) {
    status.value = "";
    error.value = "保存失败：" + (e as Error).message;
    return false;
  }
}

onBeforeUnmount(() => clearTimeout(timer));
defineExpose({ flush });
</script>

<template>
  <section class="flow-dialog-section">
    <RichTextEditor v-model="decisions" label="会议决议" :rows="7" :limit="4100000" tables
      :disabled="disabled" @update:model-value="scheduleSave" />
    <p v-if="error" role="alert" class="form-error">
      {{ error }}
      <button
        type="button"
        class="secondary"
        :disabled="disabled"
        @click="flush()"
      >
        重试
      </button>
    </p>
    <small v-else role="status">{{ status }}</small>
  </section>
</template>
